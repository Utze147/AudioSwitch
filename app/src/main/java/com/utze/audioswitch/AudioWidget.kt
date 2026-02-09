package com.utze.audioswitch

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.KeyEvent
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.edit

class AudioWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_TOGGLE = "com.utze.audioswitch.ACTION_TOGGLE"
        const val ACTION_MUTE = "com.utze.audioswitch.ACTION_MUTE"
        const val ACTION_PLAY = "com.utze.audioswitch.ACTION_PLAY"
        const val ACTION_NEXT = "com.utze.audioswitch.ACTION_NEXT"
        const val ACTION_PREV = "com.utze.audioswitch.ACTION_PREV"
        const val ACTION_OPEN_APP = "com.utze.audioswitch.ACTION_OPEN_APP"

        // ACCIÓN EXCLUSIVA PARA REFRESCAR SIN ABRIR APP
        const val ACTION_FORCE_REFRESH = "com.utze.audioswitch.ACTION_FORCE_REFRESH"

        private const val PREFS_NAME = "AudioWidgetPrefs"
        private const val KEY_LAST_PACKAGE = "last_package"
        private const val KEY_FORCE_SPEAKER = "force_speaker"

        // --- FUNCIÓN ESTÁTICA PARA QUE EL SERVICIO CONECTE LOS BOTONES ---
        fun setupButtonsStatic(context: Context, views: RemoteViews, targetPackage: String?) {
            // 1. Controles
            views.setOnClickPendingIntent(R.id.btn_prev, getPendingSelfIntent(context, ACTION_PREV, 10))
            views.setOnClickPendingIntent(R.id.btn_play, getPendingSelfIntent(context, ACTION_PLAY, 20))
            views.setOnClickPendingIntent(R.id.btn_next, getPendingSelfIntent(context, ACTION_NEXT, 30))
            views.setOnClickPendingIntent(R.id.btn_toggle, getPendingSelfIntent(context, ACTION_TOGGLE, 40))
            views.setOnClickPendingIntent(R.id.btn_mute, getPendingSelfIntent(context, ACTION_MUTE, 60))

            // 2. ABRIR APP: Al tocar Info o Carátula
            val pkgToUse = targetPackage ?: getLastPackage(context)
            val openAppIntent = getOpenAppPendingIntent(context, pkgToUse)
            views.setOnClickPendingIntent(R.id.layout_song_info, openAppIntent)
            views.setOnClickPendingIntent(R.id.img_album_art, openAppIntent)

            // 3. REFRESCAR MANUALMENTE: Al tocar SOLO EL TÍTULO
            // Si el widget se congela en Standby, esto lo despierta
            val refreshIntent = Intent(context, AudioWidget::class.java)
            refreshIntent.action = ACTION_FORCE_REFRESH
            val pendingRefresh = PendingIntent.getBroadcast(
                context, 99, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.txt_song_title, pendingRefresh)
        }

        private fun getLastPackage(context: Context): String? {
            return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_LAST_PACKAGE, null)
        }

        private fun getPendingSelfIntent(context: Context, action: String, reqCode: Int): PendingIntent {
            val intent = Intent(context, AudioWidget::class.java)
            intent.action = action
            return PendingIntent.getBroadcast(
                context, reqCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun getOpenAppPendingIntent(context: Context, targetPackage: String?): PendingIntent {
            val intent = Intent(context, AudioWidget::class.java)
            intent.action = ACTION_OPEN_APP
            if (targetPackage != null) {
                intent.putExtra("TARGET_PACKAGE", targetPackage)
            }
            return PendingIntent.getBroadcast(
                context, 50, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }

    // Al agregar el widget, forzamos un dibujado inicial
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        MusicListenerService.updateWidgetDirectly(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

        // IMPORTANTE: Ejecutamos las acciones visuales AQUÍ MISMO

        when (intent.action) {
            ACTION_FORCE_REFRESH -> {
                vibrate(context)
                Toast.makeText(context, "Refrescando...", Toast.LENGTH_SHORT).show()
                MusicListenerService.updateWidgetDirectly(context)
            }
            ACTION_MUTE -> {
                vibrate(context)
                audioManager.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
                MusicListenerService.updateWidgetDirectly(context)
            }
            ACTION_TOGGLE -> {
                vibrate(context)
                val currentForce = prefs.getBoolean(KEY_FORCE_SPEAKER, false)
                val newForce = !currentForce
                prefs.edit { putBoolean(KEY_FORCE_SPEAKER, newForce) }

                if (newForce) {
                    audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                    audioManager.isSpeakerphoneOn = true
                } else {
                    audioManager.isSpeakerphoneOn = false
                    audioManager.mode = AudioManager.MODE_NORMAL
                }
                MusicListenerService.updateWidgetDirectly(context)
            }
            ACTION_OPEN_APP -> {
                vibrate(context)
                val targetPackage = intent.getStringExtra("TARGET_PACKAGE") ?: getLastPackage(context)
                openMusicApp(context, targetPackage)
            }
            ACTION_PLAY -> {
                vibrate(context)
                sendMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

                // DOBLE ACTUALIZACIÓN (Anti-Congelamiento)
                MusicListenerService.updateWidgetDirectly(context) // Inmediata

                Handler(Looper.getMainLooper()).postDelayed({
                    MusicListenerService.updateWidgetDirectly(context) // Confirmación
                }, 400)
            }
            ACTION_NEXT -> {
                vibrate(context)
                sendMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_NEXT)
                Handler(Looper.getMainLooper()).postDelayed({
                    MusicListenerService.updateWidgetDirectly(context)
                }, 600)
            }
            ACTION_PREV -> {
                vibrate(context)
                sendMediaKey(audioManager, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                Handler(Looper.getMainLooper()).postDelayed({
                    MusicListenerService.updateWidgetDirectly(context)
                }, 600)
            }
            // Capturamos el evento de sistema también por si acaso
            "com.utze.audioswitch.ACTION_UPDATE_METADATA" -> {
                MusicListenerService.updateWidgetDirectly(context)
            }
        }
    }

    private fun vibrate(context: Context) {
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        vibrator.vibrate(VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    private fun sendMediaKey(audioManager: AudioManager, keyCode: Int) {
        val eventDown = KeyEvent(KeyEvent.ACTION_DOWN, keyCode)
        audioManager.dispatchMediaKeyEvent(eventDown)
        val eventUp = KeyEvent(KeyEvent.ACTION_UP, keyCode)
        audioManager.dispatchMediaKeyEvent(eventUp)
    }

    private fun openMusicApp(context: Context, packageName: String?) {
        var launchIntent: Intent? = null
        if (packageName != null) {
            launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        }
        if (launchIntent == null) {
            launchIntent = Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        }
        launchIntent?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(it)
        }
    }
}