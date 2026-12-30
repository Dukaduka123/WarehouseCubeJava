package com.warehousecube.scan

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.FrameLayout
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.CameraNotAvailableException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import com.warehousecube.scan.measure.LengthUnit
import com.warehousecube.scan.measure.ManualBox
import com.warehousecube.scan.measure.Measurement
import com.warehousecube.scan.measure.ScanTracker
import expo.modules.kotlin.AppContext
import expo.modules.kotlin.viewevent.EventDispatcher
import expo.modules.kotlin.views.ExpoView
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The camera with the box drawn on it, as a view of the app's screen. The screen itself (buttons,
 * the sheet with the size, the link to the computer) is the same code on both phones and is told
 * here ten times a second what the camera sees.
 */
@SuppressLint("ViewConstructor")
class ScanBoxView(context: Context, appContext: AppContext) : ExpoView(context, appContext), Scanner.Listener {
  companion object {
    /** The view that is on the screen now: what the module's functions are meant for. */
    private var shownNow = WeakReference<ScanBoxView>(null)

    fun current(): ScanBoxView? = shownNow.get()
  }

  private val onShown by EventDispatcher<Map<String, Any?>>()
  private val onFailure by EventDispatcher<Map<String, Any?>>()

  override val shouldUseAndroidLayout = true

  private val scanner = Scanner(this)
  private val surface = GLSurfaceView(context)
  private val overlay = OverlayView(context, null)
  private val main = Handler(Looper.getMainLooper())
  private val pending = AtomicBoolean(false)

  @Volatile
  private var latest: Shown? = null
  private var lastTold = 0L
  private var lastTrouble = 0L

  private var session: Session? = null
  private var wanted = false
  private var hostActive = true
  private var arRunning = false
  private var installAsked = false
  private var torchOn = false
  private var aim = true
  private var tappable = true
  private var unit = LengthUnit.IN

  init {
    val box = FrameLayout(context)
    box.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
    val fill = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
    surface.preserveEGLContextOnPause = true
    surface.setEGLContextClientVersion(2)
    surface.setEGLConfigChooser(8, 8, 8, 8, 16, 0)
    surface.setRenderer(scanner)
    surface.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
    surface.onPause()                                  // nothing is drawn before there is a session
    box.addView(surface, fill)
    box.addView(overlay, FrameLayout.LayoutParams(fill))
    addView(box)
    try {
      overlay.type(Typeface.createFromAsset(context.assets, "fonts/GeistTnum-Medium.ttf"))
    } catch (e: RuntimeException) {
      // the font is not in the app: the system's is used
    }
    overlay.setOnTouchListener { _, e ->
      if (e.action == MotionEvent.ACTION_UP && tappable && scanner.mode == Scanner.Mode.SCAN) {
        scanner.tap(e.x, e.y)                          // "measure this one"
      }
      true
    }
    shownNow = WeakReference(this)
  }

  override fun onAttachedToWindow() {
    super.onAttachedToWindow()
    shownNow = WeakReference(this)
    startAr()
  }

  override fun onDetachedFromWindow() {
    stopAr()
    session?.close()                                   // gives the camera and the sensors back
    session = null
    super.onDetachedFromWindow()
  }

  /** The app came to the front or left it. */
  fun host(active: Boolean) {
    hostActive = active
    if (active) {
      startAr()
    } else {
      stopAr()
    }
  }

  // ------------------------------------------------------------------ what the screen asks for

  fun setRunning(on: Boolean) {
    wanted = on
    if (on) {
      startAr()
    } else {
      stopAr()
    }
  }

  fun setMode(name: String) {
    scanner.mode = when (name) {
      "manual" -> Scanner.Mode.MANUAL
      "pair" -> Scanner.Mode.PAIR
      "hold" -> Scanner.Mode.HOLD
      else -> Scanner.Mode.SCAN
    }
  }

  fun setUnit(sign: String) {
    unit = LengthUnit.of(sign)
  }

  fun setAim(on: Boolean) {
    aim = on
  }

  fun setTappable(on: Boolean) {
    tappable = on
  }

  fun setTorch(on: Boolean) {
    torchOn = on
    if (arRunning) {
      scanner.torch(on)
    }
  }

  fun reset() {
    scanner.reset()
  }

  fun corner(what: Int) {
    scanner.corner(what)
  }

  // ------------------------------------------------------------------ camera, ARCore

  private fun fail(kind: String, title: String, message: String) {
    onFailure(mapOf("kind" to kind, "title" to title, "message" to message))
  }

  private fun unsupported() {
    fail(
      "unsupported", "This phone cannot measure a box",
      "The measuring needs ARCore (Google Play Services for AR), which this phone does not support. " +
        "On the loader's page of WarehouseCube a box can still be measured from a photo."
    )
  }

  private fun startAr() {
    if (!wanted || !hostActive || !isAttachedToWindow || arRunning) {
      return
    }
    if (context.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      fail(
        "camera", "The camera is needed to measure",
        "The app measures a box by looking at it with the camera. The picture stays on this phone: " +
          "nothing of it is stored or sent. Without the camera there is nothing the app can do."
      )
      return
    }
    if (session == null) {
      val activity = appContext.currentActivity
      if (activity == null) {
        main.postDelayed({ startAr() }, 250)
        return
      }
      try {
        val a = ArCoreApk.getInstance().checkAvailability(context)
        if (a.isTransient) {
          main.postDelayed({ startAr() }, 250)
          return
        }
        if (a == ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE) {
          unsupported()
          return
        }
        if (ArCoreApk.getInstance().requestInstall(activity, !installAsked) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
          installAsked = true                          // Google Play shows its own page; the app comes to the front again afterwards
          return
        }
        val s = Session(context)
        val config = Config(s)
        val depth = s.isDepthModeSupported(Config.DepthMode.AUTOMATIC)
        config.depthMode = if (depth) Config.DepthMode.AUTOMATIC else Config.DepthMode.DISABLED
        config.planeFindingMode = Config.PlaneFindingMode.HORIZONTAL
        config.focusMode = Config.FocusMode.AUTO
        config.lightEstimationMode = Config.LightEstimationMode.AMBIENT_INTENSITY
        config.updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
        s.configure(config)
        scanner.depthSupported = depth
        @Suppress("DEPRECATION")
        val rotation = (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.rotation
        scanner.session(s, rotation)
        session = s
      } catch (e: UnavailableDeviceNotCompatibleException) {
        unsupported()
        return
      } catch (e: UnavailableUserDeclinedInstallationException) {
        installAsked = false
        fail(
          "install", "Google Play Services for AR is needed",
          "The measuring uses ARCore, which Google installs as \"Google Play Services for AR\". Without it this phone cannot measure a box."
        )
        return
      } catch (e: Exception) {
        session = null
        fail(
          "stopped", "The measuring could not be started",
          "ARCore did not start on this phone" + (if (e.message == null) "." else ": " + e.message) +
            " Update \"Google Play Services for AR\" in Google Play and try again."
        )
        return
      }
    }
    try {
      session?.resume()
    } catch (e: CameraNotAvailableException) {
      fail("stopped", "The camera is not available", "Another app may be using the camera. Close it and try again.")
      return
    }
    surface.onResume()
    arRunning = true
    keepScreenOn = true
    if (torchOn) {
      scanner.torch(true)
    }
  }

  /** Stop the camera, the sensors and the drawing; the session itself is kept for coming back. */
  private fun stopAr() {
    if (!arRunning) {
      return
    }
    arRunning = false
    keepScreenOn = false
    val s = session
    if (torchOn && s != null) {
      try {
        val c = s.config
        c.flashMode = Config.FlashMode.OFF
        s.configure(c)
      } catch (e: RuntimeException) {
        // the session is going to sleep anyway
      }
    }
    surface.onPause()
    s?.pause()
  }

  // ------------------------------------------------------------------ from the camera's thread

  override fun shown(s: Shown) {
    latest = s
    if (pending.compareAndSet(false, true)) {
      main.post {
        pending.set(false)
        latest?.let { render(it) }
      }
    }
  }

  override fun failed(why: String) {
    main.post {
      if (arRunning) {
        stopAr()
        fail("stopped", "The camera stopped", why)
      }
    }
  }

  override fun trouble(what: String) {
    main.post {
      val now = SystemClock.uptimeMillis()
      if (now - lastTrouble > 5000) {
        lastTrouble = now
        onFailure(mapOf("kind" to "trouble", "title" to "A frame could not be measured", "message" to what))
      }
    }
  }

  private fun render(s: Shown) {
    if (!arRunning) {
      return
    }
    overlay.show(s, unit, aim)
    // the screen is told ten times a second, and at once when a code was read
    val now = SystemClock.uptimeMillis()
    if (s.code == null && now - lastTold < 100) {
      return
    }
    lastTold = now
    onShown(told(s))
  }

  private fun told(m: Measurement?): Map<String, Any?>? {
    if (m == null) {
      return null
    }
    return mapOf(
      "length" to m.length, "width" to m.width, "height" to m.height,
      "quality" to m.quality.key, "qualityLabel" to m.quality.label, "looks" to m.looks,
      "spread" to (if (m.spread == null) null else m.worstSpread())
    )
  }

  private fun told(s: Shown): Map<String, Any?> {
    val look = when (s.state) {
      ScanTracker.State.STABLE -> "stable"
      ScanTracker.State.UNRELIABLE -> "unreliable"
      else -> if (s.corners == null) "searching" else "scanning"
    }
    var manual: Map<String, Any?>? = null
    if (scanner.mode == Scanner.Mode.MANUAL) {
      val box = if (s.manualDone) scanner.manualBox() else null
      manual = mapOf(
        "set" to (s.manualPoints?.size ?: 0) / 3, "done" to s.manualDone, "refusal" to s.manualRefusal,
        "measurement" to told(if (box == null) null else ManualBox.measurement(box))
      )
    }
    return mapOf(
      "look" to look, "hint" to (s.hint?.text ?: ""), "progress" to s.progress, "box" to (s.corners != null),
      "a" to s.a, "b" to s.b, "h" to s.h, "depth" to s.depth, "tracking" to s.tracking,
      "measurement" to told(s.measurement), "manual" to manual, "code" to s.code
    )
  }
}
