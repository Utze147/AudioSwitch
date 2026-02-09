package com.utze.audioswitch

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val btnSettings = findViewById<Button>(R.id.btn_settings)

        if (!isNotificationServiceEnabled()) {
            // Si falta permiso, mostramos el botón rojo
            btnSettings.visibility = View.VISIBLE
            btnSettings.setOnClickListener {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
        } else {
            // Si ya tiene permiso, ocultamos el botón
            btnSettings.visibility = View.GONE
        }
    }

    override fun onResume() {
        super.onResume()
        // Checar de nuevo al volver de ajustes
        val btnSettings = findViewById<Button>(R.id.btn_settings)
        if (isNotificationServiceEnabled()) {
            btnSettings.visibility = View.GONE
        }
    }

    private fun isNotificationServiceEnabled(): Boolean {
        val pkgName = packageName
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        if (!TextUtils.isEmpty(flat)) {
            val names = flat.split(":").toTypedArray()
            for (name in names) {
                val cn = ComponentName.unflattenFromString(name)
                if (cn != null && TextUtils.equals(pkgName, cn.packageName)) {
                    return true
                }
            }
        }
        return false
    }
}