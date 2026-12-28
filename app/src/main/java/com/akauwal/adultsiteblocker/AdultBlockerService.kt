package com.akauwal.adultsiteblocker

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

class AdultBlockerService : VpnService() {

    companion object {
        const val ACTION_START = "com.akauwal.adultsiteblocker.START"
        const val ACTION_STOP = "com.akauwal.adultsiteblocker.STOP"
        private const val CHANNEL_ID = "ak_blocker_channel"
        private const val TAG = "AKAdultBlocker"
    }

    private var vpnInterface: ParcelFileDescriptor? = null
    private val running = AtomicBoolean(false)

    private val blockedDomains = setOf(
        "pornhub.com",
        "xvideos.com",
        "xnxx.com",
        "xhamster.com",
        "redtube.com",
        "youporn.com",
        "brazzers.com",
        "onlyfans.com",
        "spankbang.com",
        "tnaflix.com"
    )

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopBlocking()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                startBlocking()
                return START_STICKY
            }

            null -> {
                val enabled = getSharedPreferences(
                    "ak_blocker_settings",
                    MODE_PRIVATE
                ).getBoolean(
                    MainActivity.KEY_PROTECTION_ENABLED,
                    false
                )

                if (enabled) {
                    startBlocking()
                    return START_STICKY
                } else {
                    stopSelf()
                    return START_NOT_STICKY
                }
            }

            else -> return START_NOT_STICKY
        }
    }
    private fun startBlocking() {
        Log.i(TAG, "Starting VPN protection")
        if (running.get()) return

        createNotificationChannel()
        startForeground(1, createNotification())

        val tunnel = Builder()
            .setSession("AK Adult Site Blocker")
            .setMtu(1500)
            .addAddress("10.0.0.2", 32)
            .addDnsServer("10.0.0.1")
            .addRoute("10.0.0.1", 32)
            .establish()

        if (tunnel == null) {
            stopSelf()
            return
        }

        Log.i(TAG, "VPN tunnel established successfully")
        vpnInterface = tunnel
        running.set(true)

        thread(name = "AK-DNS-Blocker") {
            processDnsPackets(tunnel)
        }
    }

    private fun processDnsPackets(tunnel: ParcelFileDescriptor) {
        val input = FileInputStream(tunnel.fileDescriptor)
        val output = FileOutputStream(tunnel.fileDescriptor)
        val buffer = ByteArray(32767)

        try {
            while (running.get()) {
                val length = input.read(buffer)
                if (length <= 0) continue

                val packet = buffer.copyOf(length)
                if (packet.size < 28) continue

                val version = (packet[0].toInt() ushr 4) and 0x0F
                if (version != 4) continue

                val ipHeaderLength = (packet[0].toInt() and 0x0F) * 4
                if (ipHeaderLength < 20 || packet.size < ipHeaderLength + 8) continue

                val protocol = packet[9].toInt() and 0xFF
                if (protocol != 17) continue

                val sourcePort = readU16(packet, ipHeaderLength)
                val destinationPort = readU16(packet, ipHeaderLength + 2)

                if (destinationPort != 53) continue

                val dnsStart = ipHeaderLength + 8
                val dns = packet.copyOfRange(dnsStart, packet.size)
                val domain = readDomain(dns) ?: continue
                Log.i(TAG, "DNS request received: " + domain)

                val responseDns = if (isBlocked(domain)) {
                    Log.w(TAG, "BLOCKED DOMAIN: " + domain)
                    blockedResponse(dns)
                } else {
                    forwardDns(dns)
                } ?: continue

                val response = buildResponsePacket(packet, ipHeaderLength, responseDns)
                output.write(response)
            }
        } catch (e: Exception) {
            Log.e(TAG, "VPN packet processing failed", e)
        } finally {
            input.close()
            output.close()
        }
    }

    private fun readDomain(dns: ByteArray): String? {
        if (dns.size < 17) return null

        var position = 12
        val labels = mutableListOf<String>()

        while (position < dns.size) {
            val size = dns[position].toInt() and 0xFF
            position++

            if (size == 0) break
            if (size > 63 || position + size > dns.size) return null

            labels.add(
                String(dns, position, size, Charsets.US_ASCII).lowercase()
            )
            position += size
        }

        return labels.joinToString(".").takeIf { it.isNotBlank() }
    }

    private fun isBlocked(domain: String): Boolean {
        return blockedDomains.any {
            domain == it || domain.endsWith(".$it")
        }
    }

    private fun blockedResponse(query: ByteArray): ByteArray {
        val response = query.copyOf()
        if (response.size >= 4) {
            response[2] = ((response[2].toInt() or 0x80) and 0xFF).toByte()
            response[3] = ((response[3].toInt() or 0x03) and 0xFF).toByte()
        }
        return response
    }

    private fun forwardDns(query: ByteArray): ByteArray? {
        return try {
            val socket = DatagramSocket()
            try {
                if (!protect(socket)) return null
                socket.soTimeout = 4000

                val server = InetAddress.getByName("1.1.1.3")
                Log.i(TAG, "Forwarding DNS request to Cloudflare Family DNS")
                socket.send(DatagramPacket(query, query.size, server, 53))

                val responseBuffer = ByteArray(4096)
                val responsePacket = DatagramPacket(
                    responseBuffer,
                    responseBuffer.size
                )
                socket.receive(responsePacket)
                Log.i(TAG, "Cloudflare DNS response received")
                responseBuffer.copyOf(responsePacket.length)
            } finally {
                socket.close()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Cloudflare DNS forwarding failed", e)
            null
        }
    }

    private fun buildResponsePacket(
        request: ByteArray,
        ipHeaderLength: Int,
        dns: ByteArray
    ): ByteArray {
        val udpLength = 8 + dns.size
        val totalLength = ipHeaderLength + udpLength
        val result = ByteArray(totalLength)

        System.arraycopy(request, 0, result, 0, ipHeaderLength)

        // Swap source and destination IP addresses.
        System.arraycopy(request, 16, result, 12, 4)
        System.arraycopy(request, 12, result, 16, 4)

        // Set IP total length and clear checksum.
        result[2] = (totalLength shr 8).toByte()
        result[3] = totalLength.toByte()
        result[10] = 0
        result[11] = 0

        // Swap UDP ports.
        result[ipHeaderLength] = request[ipHeaderLength + 2]
        result[ipHeaderLength + 1] = request[ipHeaderLength + 3]
        result[ipHeaderLength + 2] = request[ipHeaderLength]
        result[ipHeaderLength + 3] = request[ipHeaderLength + 1]

        result[ipHeaderLength + 4] = (udpLength shr 8).toByte()
        result[ipHeaderLength + 5] = udpLength.toByte()
        result[ipHeaderLength + 6] = 0
        result[ipHeaderLength + 7] = 0

        System.arraycopy(
            dns, 0, result, ipHeaderLength + 8, dns.size
        )

        val ipChecksum = checksum(result, 0, ipHeaderLength)
        result[10] = (ipChecksum shr 8).toByte()
        result[11] = ipChecksum.toByte()

        return result
    }

    private fun readU16(data: ByteArray, offset: Int): Int {
        return ((data[offset].toInt() and 0xFF) shl 8) or
            (data[offset + 1].toInt() and 0xFF)
    }

    private fun checksum(data: ByteArray, offset: Int, length: Int): Int {
        var sum = 0L
        var i = offset
        val end = offset + length

        while (i + 1 < end) {
            sum += (((data[i].toInt() and 0xFF) shl 8) or
                (data[i + 1].toInt() and 0xFF)).toLong()
            i += 2
        }

        if (i < end) {
            sum += ((data[i].toInt() and 0xFF) shl 8).toLong()
        }

        while ((sum shr 16) != 0L) {
            sum = (sum and 0xFFFF) + (sum shr 16)
        }

        return sum.inv().toInt() and 0xFFFF
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AK Website Protection",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle("AK Adult Site Blocker")
            .setContentText("Website protection is active")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()
    }

    private fun stopBlocking() {
        running.set(false)
        try {
            vpnInterface?.close()
        } catch (e: Exception) {
        }
        vpnInterface = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopBlocking()
        super.onDestroy()
    }
}
