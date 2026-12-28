
package com.akauwal.adultsiteblocker

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusText: TextView
    private lateinit var toggleButton: Button

    private var protectionOn = false

    private val preferences by lazy {
        getSharedPreferences("ak_blocker_settings", MODE_PRIVATE)
    }

    companion object {
        private const val VPN_REQUEST = 100
        const val KEY_PROTECTION_ENABLED = "protection_enabled"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        protectionOn = preferences.getBoolean(
            KEY_PROTECTION_ENABLED, false
        )

        val black = Color.rgb(12, 12, 12)
        val gold = Color.rgb(212, 175, 55)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(28, 35, 28, 35)
            setBackgroundColor(black)
        }

        val title = TextView(this).apply {
            text = "AK ADULT SITE BLOCKER"
            textSize = 25f
            setTextColor(gold)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        val subtitle = TextView(this).apply {
            text = "Protect your browsing. Stay in control."
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }

        statusText = TextView(this).apply {
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }

        toggleButton = Button(this).apply {
            textSize = 17f
            setTextColor(Color.BLACK)
            setBackgroundColor(gold)

            setOnClickListener {
                if (protectionOn) {
                    stopProtection()
                } else {
                    requestVpnPermission()
                }
            }
        }

        val footer = TextView(this).apply {
            text = "Developed by Ak Auwal"
            textSize = 13f
            setTextColor(gold)
            gravity = Gravity.CENTER
        }

        layout.addView(title)
        layout.addView(subtitle)
        layout.addView(statusText)
        layout.addView(toggleButton)
        layout.addView(footer)

        setContentView(layout)

        updateDashboard()
    }

    private fun updateDashboard() {
        if (protectionOn) {
            statusText.text = "PROTECTION SETTING: ON"
            statusText.setTextColor(Color.GREEN)
            toggleButton.text = "TURN OFF PROTECTION"
        } else {
            statusText.text = "PROTECTION IS OFF"
            statusText.setTextColor(Color.RED)
            toggleButton.text = "TURN ON PROTECTION"
        }
    }

    private fun requestVpnPermission() {
        val intent = VpnService.prepare(this)

        if (intent != null) {
            startActivityForResult(intent, VPN_REQUEST)
        } else {
            startProtection()
        }
    }

    @Deprecated("Using activity result callback")
    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == VPN_REQUEST) {
            if (resultCode == RESULT_OK) {
                startProtection()
            } else {
                statusText.text = "VPN PERMISSION DENIED"
                statusText.setTextColor(Color.RED)
            }
        }
    }

    private fun startProtection() {
        val intent = Intent(this, AdultBlockerService::class.java).apply {
            action = AdultBlockerService.ACTION_START
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }

        protectionOn = true

        preferences.edit()
            .putBoolean(KEY_PROTECTION_ENABLED, true)
            .apply()

        updateDashboard()
    }

    private fun stopProtection() {
        protectionOn = false

        preferences.edit()
            .putBoolean(KEY_PROTECTION_ENABLED, false)
            .apply()

        val intent = Intent(this, AdultBlockerService::class.java).apply {
            action = AdultBlockerService.ACTION_STOP
        }

        startService(intent)

        updateDashboard()
    }
}
