package com.example.overlaypet

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.*
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

object Skins {
    data class Skin(val body: Int, val blush: Int, val name: String)
    val list = listOf(
        Skin(0xFFFF7EB6.toInt(), 0xFFFF3D7F.toInt(), "🌸 Pink"),
        Skin(0xFF7EB6FF.toInt(), 0xFF3D7FFF.toInt(), "💙 Blue"),
        Skin(0xFF7EFFA3.toInt(), 0xFF3DFF6D.toInt(), "💚 Green"),
        Skin(0xFFC97EFF.toInt(), 0xFF8B3DFF.toInt(), "💜 Purple"),
    )
    const val PREFS = "pet_prefs"
    const val KEY_SKIN = "skin_index"
}

object PetReactor {
    var onNotification: (() -> Unit)? = null
}

class NotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn?.packageName == packageName) return
        PetReactor.onNotification?.invoke()
    }
}

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var skinSpinner: Spinner

    private val overlayPermLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { statusText.text = "Оверлей: ${if (Settings.canDrawOverlays(this)) "✅" else "❌"} — нажми Запуск ещё раз" }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val i = Intent(this, OverlayService::class.java).apply {
            action = OverlayService.ACTION_START
            if (result.resultCode == RESULT_OK && result.data != null) {
                putExtra("code", result.resultCode)
                putExtra("data", result.data)
            }
        }
        startForegroundService(i)
        statusText.text = "🐱 Питомец запущен! Сверни приложение."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(60, 100, 60, 60)
        }
        ll.addView(TextView(this).apply { text = "Overlay Pet v2"; textSize = 24f; setPadding(0, 0, 0, 30) })

        ll.addView(TextView(this).apply { text = "Скин:"; textSize = 16f })
        skinSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, Skins.list.map { it.name })
        }
        val prefs = getSharedPreferences(Skins.PREFS, MODE_PRIVATE)
        skinSpinner.setSelection(prefs.getInt(Skins.KEY_SKIN, 0))
        ll.addView(skinSpinner)
        skinSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                prefs.edit().putInt(Skins.KEY_SKIN, pos).apply()
                if (OverlayService.isRunning) {
                    startService(Intent(this@MainActivity, OverlayService::class.java).apply {
                        action = OverlayService.ACTION_RELOAD_SKIN
                    })
                }
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        ll.addView(Button(this).apply {
            text = "🔔 Разрешить чтение уведомлений"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        })

        ll.addView(Button(this).apply {
            text = "🚀 Запустить питомца"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    projectionLauncher.launch(mpm.createScreenCaptureIntent())
                }
            }
        })

        ll.addView(Button(this).apply {
            text = "⏹ Остановить"
            setOnClickListener {
                stopService(Intent(this@MainActivity, OverlayService::class.java))
                statusText.text = "Остановлено."
            }
        })

        statusText = TextView(this).apply { text = buildStatus(); textSize = 14f; setPadding(0, 30, 0, 0) }
        ll.addView(statusText)
        setContentView(ScrollView(this).apply { addView(ll) })
    }

    override fun onResume() {
        super.onResume()
        if (::statusText.isInitialized) statusText.text = buildStatus()
    }

    private fun buildStatus(): String {
        val overlay = if (Settings.canDrawOverlays(this)) "✅" else "❌"
        val notifs = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
        return "Оверлей: $overlay   Уведомления: ${if (notifs) "✅" else "❌"}"
    }
}

class PetHandleView(
    context: Context,
    private val sizePx: Int,
    private val onDragStart: () -> Unit,
    private val onDragTo: (Float, Float) -> Unit,
    private val onDragEnd: () -> Unit,
    private val petCenter: () -> Pair<Float, Float>
) : View(context) {

    private var touchStartX = 0f
    private var touchStartY = 0f
    private var petStartX = 0f
    private var petStartY = 0f
    private var dragging = false

    override fun onMeasure(w: Int, h: Int) { setMeasuredDimension(sizePx, sizePx) }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchStartX = event.rawX; touchStartY = event.rawY
                val (px, py) = petCenter(); petStartX = px; petStartY = py
                dragging = true; onDragStart(); return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                onDragTo(petStartX + (event.rawX - touchStartX), petStartY + (event.rawY - touchStartY))
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) { dragging = false; onDragEnd() }
                return true
            }
        }
        return false
    }
}

class PetRenderView(context: Context) : View(context) {

    enum class State { WANDER, REACH, CARRY, DROP, YAWN, SNEEZE, FALL, LISTEN, NOTIFY, DRAGGED }

    var state = State.WANDER; private set
    private var stateTime = 0f
    private var stateDuration = 0f
    var petX = 0f; private set
    var petY = 0f; private set
    private var vx = 0f
    private var vy = 0f
    private var grabbed: Bitmap? = null
    private var bobPhase = 0f
    private var fps = 0f
    private var lastNs = 0L
    private var frameCount = 0
    private var accumNs = 0L
    var frameProvider: () -> Bitmap? = { null }
    var positionListener: ((Float, Float) -> Unit)? = null
    var skinIndex = 0
    private val density = resources.displayMetrics.density
    val petR = 55f * density

    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1A1A1A.toInt(); style = Paint.Style.STROKE; strokeWidth = 4f * density
    }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val blush = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFE066.toInt(); maskFilter = BlurMaskFilter(8f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val armPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFF7EB6.toInt(); strokeWidth = petR * 0.25f; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE
    }
    private val fpsPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF00FF66.toInt(); textSize = 22f; typeface = Typeface.MONOSPACE
        setShadowLayer(3f, 1f, 1f, Color.BLACK)
    }
    private val grabPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val choreographer = Choreographer.getInstance()
    private var running = true

    init {
        val dm = resources.displayMetrics
        petX = dm.widthPixels / 2f; petY = dm.heightPixels * 0.7f
        vx = 4f * density; vy = 2f * density
    }

    fun setSkin(idx: Int) { skinIndex = idx; invalidate() }
    fun startDrag() { state = State.DRAGGED; invalidate() }
    fun dragTo(x: Float, y: Float) {
        petX = x.coerceIn(petR, width - petR); petY = y.coerceIn(petR, height - petR)
        positionListener?.invoke(petX, petY); invalidate()
    }
    fun endDrag() { state = State.WANDER; stateTime = 0f; stateDuration = 0.5f; invalidate() }
    fun reactToNotification() {
        if (state == State.DRAGGED) return
        state = State.NOTIFY; stateTime = 0f; stateDuration = 2.2f; grabbed = null; invalidate()
    }

    private val frameCb = object : Choreographer.FrameCallback {
        override fun doFrame(ns: Long) {
            if (!running) return
            tick(ns); invalidate(); choreographer.postFrameCallback(this)
        }
    }

    private fun tick(ns: Long) {
        val dt = if (lastNs == 0L) 0.016f else (ns - lastNs) / 1_000_000_000f
        lastNs = ns
        frameCount++; accumNs += (dt * 1_000_000_000L).toLong()
        if (accumNs >= 500_000_000L) {
            fps = frameCount * 1_000_000_000f / accumNs; frameCount = 0; accumNs = 0
        }
        stateTime += dt
        if (state == State.WANDER && Random.nextFloat() < 0.003f) {
            when (Random.nextInt(6)) {
                0 -> enterAction(State.YAWN, 1.6f)
                1 -> enterAction(State.SNEEZE, 0.9f)
                2 -> enterAction(State.FALL, 2.2f)
                3 -> enterAction(State.LISTEN, 2.0f)
                4 -> if (frameProvider() != null) { state = State.REACH; stateTime = 0f; stateDuration = 0.35f }
                5 -> { vx = -vx; vy = -vy }
            }
        }
        when (state) {
            State.WANDER -> { petX += vx; petY += vy; clampBounds(); bobPhase += dt * 12f }
            State.REACH -> if (stateTime >= stateDuration) {
                tryGrab()
                if (grabbed != null) enterAction(State.CARRY, Random.nextFloat() * 3f + 2f) else state = State.WANDER
            }
            State.CARRY -> {
                petX += vx * 0.7f; petY += vy * 0.7f; clampBounds()
                if (stateTime >= stateDuration) { state = State.DROP; stateTime = 0f; stateDuration = 0.4f }
            }
            State.DROP -> if (stateTime >= stateDuration) { grabbed = null; state = State.WANDER }
            State.YAWN, State.SNEEZE, State.FALL, State.LISTEN, State.NOTIFY -> {
                if (stateTime >= stateDuration) { state = State.WANDER; stateTime = 0f }
            }
            State.DRAGGED -> {}
        }
    }

    private fun enterAction(s: State, dur: Float) { state = s; stateTime = 0f; stateDuration = dur }
    private fun clampBounds() {
        if (petX < petR) { petX = petR; vx = -vx }
        if (petX > width - petR) { petX = width - petR; vx = -vx }
        if (petY < petR) { petY = petR; vy = -vy }
        if (petY > height - petR) { petY = height - petR; vy = -vy }
        positionListener?.invoke(petX, petY)
    }

    private fun tryGrab() {
        val bmp = frameProvider() ?: return
        val dirX = if (vx >= 0) 1 else -1
        val grabCx = (petX + dirX * petR * 1.2f).toInt(); val grabCy = petY.toInt()
        val size = (petR * 1.8f).toInt().coerceIn(80, 200)
        val left = (grabCx - size / 2).coerceIn(0, (bmp.width - size).coerceAtLeast(0))
        val top = (grabCy - size / 2).coerceIn(0, (bmp.height - size).coerceAtLeast(0))
        val right = (left + size).coerceAtMost(bmp.width); val bottom = (top + size).coerceAtMost(bmp.height)
        if (right - left < 40 || bottom - top < 40) return
        try { grabbed = Bitmap.createBitmap(bmp, left, top, right - left, bottom - top) } catch (_: Exception) {}
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val cx = petX; val cy = petY; val bob = sin(bobPhase) * 6f * density
        canvas.drawOval(RectF(cx - petR * 0.7f, cy + petR * 0.6f, cx + petR * 0.7f, cy + petR * 1.0f),
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x44000000 })
        var rotation = 0f
        when (state) { State.FALL -> rotation = 90f * minOf(stateTime * 3f, 1f); State.LISTEN -> rotation = -10f }
        var shakeX = 0f; if (state == State.SNEEZE) shakeX = sin(stateTime * 80f) * 5f * density
        canvas.save(); canvas.rotate(rotation, cx, cy); canvas.translate(shakeX, 0f)
        val skin = Skins.list[skinIndex.coerceIn(0, Skins.list.size - 1)]
        bodyPaint.color = skin.body
        canvas.drawCircle(cx, cy + bob, petR, bodyPaint); canvas.drawCircle(cx, cy + bob, petR, outline)
        if (state == State.YAWN) {
            drawClosedEye(canvas, cx - petR * 0.42f, cy + bob); drawClosedEye(canvas, cx + petR * 0.42f, cy + bob)
        } else {
            drawEye(canvas, cx - petR * 0.42f, cy + bob, state == State.LISTEN)
            drawEye(canvas, cx + petR * 0.42f, cy + bob, state == State.LISTEN)
        }
        if (state == State.NOTIFY) {
            glow.alpha = (((sin(stateTime * 8f) * 0.5f + 0.5f) * 200).toInt()).coerceIn(0, 255)
            canvas.drawCircle(cx - petR * 0.42f, cy + bob, petR * 0.35f, glow)
            canvas.drawCircle(cx + petR * 0.42f, cy + bob, petR * 0.35f, glow)
        }
        blush.color = skin.blush
        canvas.drawOval(RectF(cx - petR * 0.75f, cy + bob + petR * 0.15f, cx - petR * 0.35f, cy + bob + petR * 0.35f), blush)
        canvas.drawOval(RectF(cx + petR * 0.35f, cy + bob + petR * 0.15f, cx + petR * 0.75f, cy + bob + petR * 0.35f), blush)
        when (state) {
            State.YAWN -> {
                val r = RectF(cx - petR * 0.22f, cy + bob + petR * 0.05f, cx + petR * 0.22f, cy + bob + petR * 0.45f)
                canvas.drawOval(r, white); canvas.drawOval(r, outline)
            }
            State.SNEEZE -> canvas.drawCircle(cx, cy + bob + petR * 0.22f, petR * 0.13f, outline)
            else -> canvas.drawArc(RectF(cx - petR * 0.2f, cy + bob + petR * 0.05f, cx + petR * 0.2f, cy + bob + petR * 0.35f), 0f, 180f, false, outline)
        }
        if (state == State.NOTIFY) {
            armPaint.color = skin.body
            val wave = sin(stateTime * 20f)
            val startX = cx + petR * 0.55f; val startY = cy + bob - petR * 0.25f
            val angle = -0.7f + wave * 0.6f; val len = petR * 1.4f
            val ex = startX + cos(angle) * len; val ey = startY + sin(angle) * len
            canvas.drawLine(startX, startY, ex, ey, armPaint); canvas.drawCircle(ex, ey, petR * 0.22f, armPaint)
        }
        canvas.restore()
        grabbed?.let { bmp ->
            val alpha = if (state == State.DROP) ((1f - stateTime / stateDuration).coerceIn(0f, 1f) * 255).toInt() else 255
            grabPaint.alpha = alpha
            val holderX = if (vx >= 0) cx + petR * 0.3f else cx - petR * 0.3f - bmp.width
            canvas.drawBitmap(bmp, holderX, cy - bmp.height * 0.7f, grabPaint)
        }
        canvas.drawText("FPS %.0f".format(fps), 16f * density, 40f * density, fpsPaint)
    }

    private fun drawEye(c: Canvas, x: Float, y: Float, lookUp: Boolean) {
        val w = petR * 0.30f; val h = petR * 0.42f
        val r = RectF(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        c.drawOval(r, white); c.drawOval(r, outline)
        val pupilY = if (lookUp) y - h * 0.25f else y - h * 0.10f
        c.drawCircle(x + w * 0.15f, pupilY, w * 0.28f, black)
        c.drawCircle(x + w * 0.32f, pupilY - w * 0.2f, w * 0.11f, white)
    }

    private fun drawClosedEye(c: Canvas, x: Float, y: Float) {
        c.drawArc(RectF(x - petR * 0.22f, y - petR * 0.05f, x + petR * 0.22f, y + petR * 0.15f), 200f, 140f, false, outline)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); running = true; choreographer.postFrameCallback(frameCb) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); running = false; choreographer.removeFrameCallback(frameCb) }
}

class OverlayService : Service() {

    companion object {
        const val ACTION_START = "START"
        const val ACTION_RELOAD_SKIN = "RELOAD_SKIN"
        const val CHANNEL_ID = "pet_overlay_channel"
        const val NOTIF_ID = 42
        var isRunning = false
    }

    private lateinit var wm: WindowManager
    private var renderView: PetRenderView? = null
    private var handleView: PetHandleView? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var mediaProjection: MediaProjection? = null
    private var imageReader: ImageReader? = null
    private val lastFrame = AtomicReference<Bitmap?>(null)
    private val density get() = resources.displayMetrics.density
    private var handleSize = 0

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        handleSize = (55 * 2 * density).toInt()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIF_ID, buildNotification())
        when (intent?.action) {
            ACTION_RELOAD_SKIN -> {
                val idx = getSharedPreferences(Skins.PREFS, MODE_PRIVATE).getInt(Skins.KEY_SKIN, 0)
                renderView?.setSkin(idx)
            }
            ACTION_START -> {
                val code = intent.getIntExtra("code", 0)
                val data: Intent? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("data", Intent::class.java)
                    else @Suppress("DEPRECATION") intent.getParcelableExtra("data")
                if (data != null && mediaProjection == null) {
                    val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    mediaProjection = mpm.getMediaProjection(code, data)
                    startCapture()
                }
                if (renderView == null) attachOverlay()
            }
        }
        return START_STICKY
    }

    private fun startCapture() {
        val dm = resources.displayMetrics; val w = dm.widthPixels; val h = dm.heightPixels
        imageReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        mediaProjection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { mediaProjection = null }
        }, Handler(Looper.getMainLooper()))
        mediaProjection?.createVirtualDisplay("pet_capture", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, imageReader?.surface, null, Handler(Looper.getMainLooper()))
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                val plane = image.planes[0]; val buffer = plane.buffer
                val pixelStride = plane.pixelStride; val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width
                val bmp = Bitmap.createBitmap(image.width + rowPadding / pixelStride, image.height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(buffer)
                lastFrame.set(Bitmap.createBitmap(bmp, 0, 0, image.width, image.height))
            } catch (_: Exception) {} finally { image.close() }
        }, Handler(Looper.getMainLooper()))
    }

    private fun attachOverlay() {
        val renderParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START }

        val skinIdx = getSharedPreferences(Skins.PREFS, MODE_PRIVATE).getInt(Skins.KEY_SKIN, 0)
        val rv = PetRenderView(this).apply { frameProvider = { lastFrame.get() }; skinIndex = skinIdx }
        renderView = rv
        wm.addView(rv, renderParams)

        handleParams = WindowManager.LayoutParams(
            handleSize, handleSize, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSPARENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (rv.petX - handleSize / 2).toInt(); y = (rv.petY - handleSize / 2).toInt()
        }

        val hv = PetHandleView(this, handleSize, { rv.startDrag() }, { x, y -> rv.dragTo(x, y) }, { rv.endDrag() }, { rv.petX to rv.petY })
        handleView = hv
        wm.addView(hv, handleParams)

        rv.positionListener = { px, py ->
            handleParams?.let {
                it.x = (px - handleSize / 2).toInt(); it.y = (py - handleSize / 2).toInt()
                runCatching { wm.updateViewLayout(hv, it) }
            }
        }
        PetReactor.onNotification = { rv.reactToNotification() }
    }

    private fun createChannel() {
        val mgr = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        mgr.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Pet Overlay", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Питомец бегает 🐱")
            .setContentText("Тащи его пальцем")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true).build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy(); isRunning = false; PetReactor.onNotification = null
        renderView?.let { runCatching { wm.removeView(it) } }
        handleView?.let { runCatching { wm.removeView(it) } }
        mediaProjection?.stop(); imageReader?.close()
    }
}
