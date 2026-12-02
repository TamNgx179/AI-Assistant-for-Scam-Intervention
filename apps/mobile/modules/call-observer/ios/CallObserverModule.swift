import ExpoModulesCore
import CallKit

private final class CallStateDelegate: NSObject, CXCallObserverDelegate {
  var onChange: (() -> Void)?

  func callObserver(_ callObserver: CXCallObserver, callChanged call: CXCall) {
    onChange?()
  }
}

public class CallObserverModule: Module {
  private var observer: CXCallObserver?
  // CXCallObserver keeps its delegate weakly, so retain it for the observation lifetime.
  private var callDelegate: CallStateDelegate?

  private func snapshot() -> [String: String] {
    guard let observer else { return ["state":"unknown", "source":"unavailable"] }
    return ["state": observer.calls.contains(where: { !$0.hasEnded }) ? "active" : "inactive", "source":"callkit"]
  }

  private func stopObserving() {
    observer?.setDelegate(nil, queue: nil)
    callDelegate?.onChange = nil
    observer = nil
    callDelegate = nil
  }

  public func definition() -> ModuleDefinition {
    Name("SecureSharkCallObserver")
    Events("onCallStateChanged")

    AsyncFunction("start") { () -> [String:String] in
      if self.observer == nil {
        let observer = CXCallObserver()
        let delegate = CallStateDelegate()
        delegate.onChange = { [weak self] in
          guard let self, self.observer != nil else { return }
          self.sendEvent("onCallStateChanged", self.snapshot())
        }
        self.observer = observer
        self.callDelegate = delegate
        observer.setDelegate(delegate, queue: .main)
      }
      return self.snapshot()
    }.runOnQueue(.main)
    AsyncFunction("snapshot") { () -> [String:String] in self.snapshot() }.runOnQueue(.main)
    AsyncFunction("stop") { self.stopObserving() }.runOnQueue(.main)
    OnDestroy { self.stopObserving() }
  }
}
