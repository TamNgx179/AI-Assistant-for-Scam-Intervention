import ExpoModulesCore
import CallKit

public class CallObserverModule: Module {
  private var observer: CXCallObserver?
  private func snapshot() -> [String: String] {
    guard let observer else { return ["state":"unknown", "source":"unavailable"] }
    return ["state": observer.calls.contains(where: { !$0.hasEnded }) ? "active" : "inactive", "source":"callkit"]
  }
  public func definition() -> ModuleDefinition {
    Name("SecureSharkCallObserver")
    AsyncFunction("start") { () -> [String:String] in
      self.observer = CXCallObserver()
      return self.snapshot()
    }.runOnQueue(.main)
    AsyncFunction("snapshot") { () -> [String:String] in self.snapshot() }.runOnQueue(.main)
    AsyncFunction("stop") { self.observer = nil }.runOnQueue(.main)
    OnDestroy { self.observer = nil }
  }
}
