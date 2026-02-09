package com.utze.audioswitch

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.widget.RemoteViews
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat

class MusicListenerService : NotificationListenerService() {

    // --- VARIABLES PARA EL "HOOK" DIRECTO ---
    private var activeController: MediaController? = null
    private lateinit var sessionManager: MediaSessionManager

    // Este es el espía que vigila los cambios internos del reproductor
    private val mediaCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            // ¡BUM! Cambio de estado (Play/Pause) detectado al instante
            updateWidgetDirectly(this@MusicListenerService)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            // ¡BUM! Cambio de canción detectado al instante
            updateWidgetDirectly(this@MusicListenerService)
        }
    }

    // Listener para detectar si cambias de Spotify a YouTube, por ejemplo
    private val sessionsChangedListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        registerMediaCallback(controllers)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        startForegroundService()

        // Configurar el Hook Activo
        sessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        try {
            val componentName = ComponentName(this, MusicListenerService::class.java)

            // 1. Empezar a escuchar cambios de sesión
            sessionManager.addOnActiveSessionsChangedListener(sessionsChangedListener, componentName)

            // 2. Enganchar al controlador actual inmediatamente
            registerMediaCallback(sessionManager.getActiveSessions(componentName))

        } catch (e: SecurityException) {
            e.printStackTrace()
        }

        updateWidgetDirectly(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        // Limpieza para no dejar fugas de memoria
        activeController?.unregisterCallback(mediaCallback)
        try {
            sessionManager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (_: Exception) {}
    }

    // Función auxiliar para enganchar el callback al reproductor actual
    private fun registerMediaCallback(controllers: List<MediaController>?) {
        // Desenganchar del anterior (ej: dejar de escuchar Spotify)
        activeController?.unregisterCallback(mediaCallback)

        // Enganchar al nuevo (ej: escuchar YouTube)
        activeController = controllers?.firstOrNull()
        activeController?.registerCallback(mediaCallback)

        // Forzar actualización visual ya que cambiamos de app
        updateWidgetDirectly(this)
    }

    // --- MANTENEMOS LOS LISTENERS DE NOTIFICACIÓN COMO RESPALDO ---
    override fun onNotificationPosted(sbn: StatusBarNotification?) { updateWidgetDirectly(this) }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) { updateWidgetDirectly(this) }

    private fun startForegroundService() {
        val channelId = "AudioSwitchService"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Servicio Widget", NotificationManager.IMPORTANCE_LOW)
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("AudioSwitch Activo")
            .setContentText("Widget Sincronizado")
            .setSmallIcon(R.drawable.ic_music_note)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        try { startForeground(1, notification) } catch (e: Exception) {}
    }

    companion object {
        var currentBitmap: Bitmap? = null

        fun updateWidgetDirectly(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val ids = appWidgetManager.getAppWidgetIds(ComponentName(context, AudioWidget::class.java))
            if (ids.isEmpty()) return

            val sessionManager = context.getSystemService(MEDIA_SESSION_SERVICE) as MediaSessionManager
            val audioManager = context.getSystemService(AUDIO_SERVICE) as AudioManager
            val prefs = context.getSharedPreferences("AudioWidgetPrefs", Context.MODE_PRIVATE)

            // --- A. OBTENER DATOS (Usando el controlador activo si es posible) ---
            // Intentamos obtener las sesiones de nuevo para asegurar datos frescos
            val controllers = try {
                sessionManager.getActiveSessions(ComponentName(context, MusicListenerService::class.java))
            } catch (_: SecurityException) { null }

            val controller = controllers?.firstOrNull()

            var title = "Listo para reproducir"
            var artist = ""
            var sourceApp = "App"
            var isPlaying = false

            if (controller != null) {
                val metadata = controller.metadata
                val playbackState = controller.playbackState

                title = metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: title
                artist = metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "Desconocido"
                val rawPkg = controller.packageName
                sourceApp = rawPkg.substringAfterLast(".").replaceFirstChar { it.uppercase() }

                isPlaying = playbackState?.state == PlaybackState.STATE_PLAYING

                val originalBitmap = metadata?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                if (originalBitmap != null) {
                    currentBitmap = scaleBitmap(originalBitmap)
                }
            }

            // --- B. ESTADO MUTE Y SALIDA ---
            val isMuted = if (Build.VERSION.SDK_INT >= 23) {
                audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
            } else {
                audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
            }

            val forceSpeaker = prefs.getBoolean("force_speaker", false)
            var deviceName = "Altavoz"

            if (forceSpeaker) {
                deviceName = "Altavoz (Forzado)"
            } else {
                val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                val hasBtPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    ActivityCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                } else { true }

                for (device in devices) {
                    if (device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
                        deviceName = if (hasBtPermission) device.productName.toString() else "Bluetooth"
                        break
                    } else if (device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                        device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES) {
                        deviceName = "Audífonos"
                        break
                    }
                }
            }

            // --- C. PINTAR WIDGET ---
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_layout)

                views.setTextViewText(R.id.txt_song_title, title)
                views.setTextViewText(R.id.txt_song_artist, artist)
                views.setTextViewText(R.id.txt_song_source, sourceApp)
                views.setTextViewText(R.id.txt_output_device, deviceName)

                views.setImageViewResource(R.id.btn_play, if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
                views.setImageViewResource(R.id.btn_mute, if (isMuted) R.drawable.ic_volume_off else R.drawable.ic_volume_on)

                if (currentBitmap != null) {
                    views.setImageViewBitmap(R.id.img_album_art, currentBitmap)
                } else {
                    views.setImageViewResource(R.id.img_album_art, R.drawable.ic_music_note)
                }

                // RECONECTAR BOTONES
                AudioWidget.setupButtonsStatic(context, views, controller?.packageName)

                appWidgetManager.updateAppWidget(id, views)
            }
        }

        private fun scaleBitmap(bitmap: Bitmap): Bitmap {
            val maxDimension = 256
            val aspectRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
            val width = if (aspectRatio > 1) maxDimension else (maxDimension * aspectRatio).toInt()
            val height = if (aspectRatio > 1) (maxDimension / aspectRatio).toInt() else maxDimension
            val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
            return getRoundedCornerBitmap(scaled, 24f)
        }

        private fun getRoundedCornerBitmap(bitmap: Bitmap, pixels: Float): Bitmap {
            val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val color = -0xbdbdbe
            val paint = Paint()
            val rect = Rect(0, 0, bitmap.width, bitmap.height)
            val rectF = RectF(rect)
            paint.isAntiAlias = true
            canvas.drawARGB(0, 0, 0, 0)
            paint.color = color
            canvas.drawRoundRect(rectF, pixels, pixels, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(bitmap, rect, rect, paint)
            return output
        }
    }
}