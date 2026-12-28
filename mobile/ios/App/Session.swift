import SwiftUI
import WebKit

struct Meeting: Decodable, Identifiable {
    struct Booking: Decodable {
        let id: String
        let soloAvailable, onlySolo: Bool
    }
    struct Wait: Decodable {
        let watching, solo, onlySolo: Bool
    }
    struct Dates: Decodable {
        let start, end: TimeInterval
        let area: String
    }
    let id, title, task, status, label, timing, extra, details: String
    let booking: Booking?
    let next, reliability: String?
    let wait: Wait?
    let calendar: Dates?
    let joined, host, active, remind, canAttend, upcoming: Bool
}

private struct Response: Decodable {
    let status: String
    let roomId: String?
    let events: [Meeting]?
    let checkIn: Bool?
    let tonight: String?
}

@MainActor
final class Session: NSObject, ObservableObject, WKNavigationDelegate, WKUIDelegate {
    enum Page { case explore, calendar }
    @Published var page: Page?
    @Published var waiting = false
    @Published var checkIn = false
    @Published var tonight: String?
    @Published var notice: String?
    @Published var meetings: [Meeting] = []
    private(set) var version = 0
    private var gate: Task<Void, Never>?
    private let host = Bundle.main.object(forInfoDictionaryKey: "AphroditeHost") as? String ?? ""
    private var origin: String { "https://" + host }
    private var configured: Bool {
        !host.hasSuffix(".invalid") && host.range(of: #"^[a-z0-9][a-z0-9.-]{0,251}[a-z0-9]$"#,
                                                   options: .regularExpression) != nil
    }
    private let script = Bundle.main.url(forResource: "garden", withExtension: "js")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
    private let alertScript = Bundle.main.url(forResource: "alerts", withExtension: "js")
        .flatMap { try? String(contentsOf: $0, encoding: .utf8) }
    var onReady: (() -> Void)?
    let browser: WKWebView

    override init() {
        let config = WKWebViewConfiguration()
        config.limitsNavigationsToAppBoundDomains = true
        config.allowsInlineMediaPlayback = true
        config.preferences.javaScriptCanOpenWindowsAutomatically = false
        browser = WKWebView(frame: .zero, configuration: config)
        super.init()
        browser.navigationDelegate = self
        browser.uiDelegate = self
        browser.allowsBackForwardNavigationGestures = true
        open("/")
    }

    private func allowed(_ url: URL?) -> Bool {
        guard let url else { return false }
        return url.scheme == "https" && url.host == host && (url.port == nil || url.port == 443)
            && url.user == nil && url.password == nil
    }

    func send(_ action: String, provider: String = "voip", value: String = "",
              expires: Double = 0, mode: String = "") async -> String {
        guard allowed(browser.url), !browser.isLoading, let alertScript else { return "web" }
        let args: [String: Any] = ["site": origin, "action": action, "provider": provider,
                                   "value": value, "expires": expires, "mode": mode]
        // Use the completion explicitly. The overload with a default nil handler
        // returns Void, which would discard the result from the alert adapter.
        return await withCheckedContinuation { reply in
            browser.callAsyncJavaScript(
                "return await (\(alertScript))(site, action, provider, value, expires, mode)",
                arguments: args, in: nil, in: .page
            ) { result in
                switch result {
                case .success(let status as String): reply.resume(returning: status)
                default: reply.resume(returning: "error")
                }
            }
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        onReady?()
    }

    func showWeb() {
        version += 1
        gate?.cancel()
        page = nil
        waiting = false
        checkIn = false
        tonight = nil
        meetings = []
    }

    func open(_ path: String) {
        showWeb()
        guard configured, let url = URL(string: origin + path), allowed(url) else {
            notice = "Configura APHRODITE_HOST con il dominio HTTPS della VPS."
            return
        }
        notice = nil
        browser.load(URLRequest(url: url))
    }

    func load(_ destination: Page, _ action: String = "list", id: String = "", enabled: Bool = false) {
        guard allowed(browser.url), let script else { open("/garden"); return }
        showWeb()
        let current = version
        page = destination
        waiting = true
        notice = nil
        let args: [String: Any] = ["site": origin, "action": action, "id": id, "enabled": enabled,
                                   "view": destination == .calendar ? "calendar" : "explore"]
        browser.callAsyncJavaScript("return await (\(script))(site, action, id, enabled, view)",
                                    arguments: args, in: nil, in: .page) { [weak self] value in
            guard let self, current == self.version else { return }
            self.waiting = false
            do {
                guard let text = try value.get() as? String else { throw URLError(.cannotDecodeContentData) }
                let data = try JSONDecoder().decode(Response.self, from: Data(text.utf8))
                switch data.status {
                case "ok":
                    self.checkIn = data.checkIn == true
                    self.tonight = data.tonight
                    self.meetings = data.events ?? []
                    self.monitor(current)
                case "room":
                    guard let room = data.roomId, room == id else { throw URLError(.badServerResponse) }
                    self.open("/groups?room=" + room)
                case "login":
                    self.open("/login")
                case "web":
                    self.showWeb()
                    self.notice = "Accedi o sblocca Aphrodite per continuare."
                default: throw URLError(.badServerResponse)
                }
            } catch {
                self.showWeb()
                self.notice = "Aggiorna Esplora per verificare la disponibilità."
            }
        }
    }

    // The browser's existing lock remains authoritative over native screens.
    private func monitor(_ current: Int) {
        gate = Task { [weak self] in
            while !Task.isCancelled {
                do { try await Task.sleep(nanoseconds: 800_000_000) } catch { return }
                guard let self, self.version == current else { return }
                let result = try? await self.browser.evaluateJavaScript("""
                    !!(window.APHRODITE?.meId && window.DevicePrivacy?.locked === false &&
                        !document.querySelector('.call-overlay[data-state=incoming]'))
                    """)
                guard self.version == current else { return }
                if result as? Bool != true || !self.allowed(self.browser.url) { self.showWeb(); return }
            }
        }
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        decisionHandler(navigationAction.targetFrame != nil && allowed(navigationAction.request.url) ? .allow : .cancel)
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        showWeb()
        notice = nil
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        if (error as NSError).code != NSURLErrorCancelled { notice = "Connessione non disponibile. Riprova da Web." }
    }

    func webView(_ webView: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin,
                 initiatedByFrame frame: WKFrameInfo, type: WKMediaCaptureType,
                 decisionHandler: @escaping (WKPermissionDecision) -> Void) {
        guard frame.isMainFrame, allowed(frame.request.url), origin.host == host,
              origin.protocol == "https" else { decisionHandler(.deny); return }
        showWeb()
        decisionHandler(.prompt)
    }

    private func ask(_ prompt: String, confirm: Bool, callback: @escaping (Bool) -> Void) {
        guard let controller = browser.window?.rootViewController,
              controller.presentedViewController == nil, allowed(browser.url) else { callback(false); return }
        let dialog = UIAlertController(title: "Aphrodite", message: prompt, preferredStyle: .alert)
        if confirm { dialog.addAction(UIAlertAction(title: "Annulla", style: .cancel) { _ in callback(false) }) }
        dialog.addAction(UIAlertAction(title: "OK", style: .default) { _ in callback(true) })
        controller.present(dialog, animated: true)
    }

    func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (Bool) -> Void) {
        ask(message, confirm: true, callback: completionHandler)
    }

    func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping () -> Void) {
        ask(message, confirm: false) { _ in completionHandler() }
    }
}
