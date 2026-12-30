package com.warehousecube.scan

import expo.modules.kotlin.modules.Module
import expo.modules.kotlin.modules.ModuleDefinition

/**
 * The box scanner as the app's screens see it: a view (the camera with the box drawn on it) and
 * the few things that are asked of it. The same on both phones; here over ARCore.
 */
class ScanBoxModule : Module() {
  override fun definition() = ModuleDefinition {
    Name("ScanBox")

    /** Start again with nothing known of any box. */
    AsyncFunction("reset") {
      ScanBoxView.current()?.reset()
    }

    /** Set a corner where the middle of the view points (1), or take the last one back (-1). */
    AsyncFunction("corner") { what: Int ->
      ScanBoxView.current()?.corner(what)
    }

    OnActivityEntersForeground {
      ScanBoxView.current()?.let { v -> v.post { v.host(true) } }
    }

    OnActivityEntersBackground {
      ScanBoxView.current()?.let { v -> v.post { v.host(false) } }
    }

    View(ScanBoxView::class) {
      Events("onShown", "onFailure")

      Prop("running") { view: ScanBoxView, on: Boolean ->
        view.setRunning(on)
      }
      Prop("mode") { view: ScanBoxView, name: String ->
        view.setMode(name)
      }
      Prop("unit") { view: ScanBoxView, sign: String ->
        view.setUnit(sign)
      }
      Prop("aim") { view: ScanBoxView, on: Boolean ->
        view.setAim(on)
      }
      Prop("tappable") { view: ScanBoxView, on: Boolean ->
        view.setTappable(on)
      }
      Prop("torch") { view: ScanBoxView, on: Boolean ->
        view.setTorch(on)
      }
    }
  }
}
