package com.example.crysfortuna

import android.app.*
import android.content.*
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.TextView

class BoostService : Service() {

    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var wm: WindowManager? = null
    private var hud: TextView? = null
    private var glView: BlendView? = null

    var multiplier = 2
    var sharpen = 0.3f

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, buildNote())
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data: Intent? = intent?.getParcelableExtra("data")
        multiplier = intent?.getIntExtra("mult", 2) ?: 2
        sharpen = intent?.getFloatExtra("sharp", 0.3f) ?: 0.3f
        if (data != null) begin(code, data)
        return START_NOT_STICKY
    }

    private fun begin(code: Int, data: Intent) {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = mpm.getMediaProjection(code, data)
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, Handler(Looper.getMainLooper()))

        val m = DisplayMetrics()
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
        val w = m.widthPixels / 2
        val h = m.heightPixels / 2

        glView = BlendView(this, w, h)
        glView!!.multiplier = multiplier
        glView!!.sharpen = sharpen

        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        reader!!.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            glView?.pushFrame(img)
            img.close()
        }, Handler(Looper.getMainLooper()))

        display = projection!!.createVirtualDisplay(
            "crys", w, h, m.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader!!.surface, null, null
        )

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm!!.addView(glView, lp)

        hud = TextView(this).apply {
            setTextColor(0xFF2CFF8F.toInt())
            textSize = 13f
            setBackgroundColor(0xAA000000.toInt())
            setPadding(16, 8, 16, 8)
        }
        val hl = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 20; y = 20 }
        wm!!.addView(hud, hl)

        glView!!.onStats = { real, out ->
            hud?.post { hud?.text = "CRYSFORTUNA  real " + real + "  out " + out }
        }
    }

    private fun buildNote(): Notification {
        val ch = "crys"
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(ch, "CRYSFORTUNA", NotificationManager.IMPORTANCE_LOW))
        return Notification.Builder(this, ch)
            .setContentTitle("CRYSFORTUNA is boosting")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .build()
    }

    override fun onDestroy() {
        glView?.let { wm?.removeView(it) }
        hud?.let { wm?.removeView(it) }
        display?.release()
        reader?.close()
        projection?.stop()
        super.onDestroy()
    }
}
