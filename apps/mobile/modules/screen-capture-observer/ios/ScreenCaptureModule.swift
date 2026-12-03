import ExpoModulesCore
import UIKit

/// P28a: UIScreen.isCaptured (recorded, mirrored or AirPlay) and its change notification. State only.
public class ScreenCaptureModule: Module {
  private var observer: NSObjectProtocol?

  private func state() -> String {
    UIScreen.main.isCaptured ? "on" : "off"
  }

  private func stopObserving() {
    if let observer { NotificationCenter.default.removeObserver(observer) }
    observer = nil
  }

  public func definition() -> ModuleDefinition {
    Name("SecureSharkScreenCapture")
    Events("onChange")
    AsyncFunction("start") { () -> [String: String] in
      if self.observer == nil {
        self.observer = NotificationCenter.default.addObserver(
          forName: UIScreen.capturedDidChangeNotification, object: nil, queue: .main
        ) { [weak self] _ in
          guard let self else { return }
          self.sendEvent("onChange", ["state": self.state()])
        }
      }
      return ["state": self.state(), "source": "uiscreen"]
    }.runOnQueue(.main)
    AsyncFunction("stop") { () -> Void in self.stopObserving() }.runOnQueue(.main)
    // iOS has no FLAG_SECURE equivalent for a whole window; masking in JS covers it.
    AsyncFunction("setSecure") { (_: Bool) -> Bool in false }
    OnDestroy { self.stopObserving() }
  }
}