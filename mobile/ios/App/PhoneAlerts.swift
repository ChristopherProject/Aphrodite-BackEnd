import AVFoundation
import CallKit
import PushKit
import UIKit
import UserNotifications
import WebKit

/// Keep WebRTC, the session and all signaling inside the app-bound page.
/// The system UI receives a generic display name and an opaque call reference.
/// PushKit and CallKit both register their delegate on the main queue.
@MainActor
final class PhoneAlerts: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate,
                         @preconcurrency PKPushRegistryDelegate, @preconcurrency CXProviderDelegate {
    lazy var session: Session = {
        let session = Session()
        session.onReady = { [weak self] in self?.refresh() }
        return session
    }()
    private(set) var enabled: Bool {
        get { UserDefaults.standard.bool(forKey: "nativeAlerts") }
        set { UserDefaults.standard.set(newValue, forKey: "nativeAlerts") }
    }
    private var tokens = [String:String]()
    private var pushRegistry: PKPushRegistry?
    private let controller = CXCallController()
    private lazy var calls: CXProvider = {
        let config = CXProviderConfiguration()
        config.maximumCallGroups = 1
        config.maximumCallsPerCallGroup = 1
        config.supportedHandleTypes = [.generic]
        config.supportsVideo = true
        config.includesCallsInRecents = false
        let calls = CXProvider(configuration: config)
        calls.setDelegate(self, queue: .main)
        return calls
    }()
    private var current: Ring?

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        if enabled { register() }
        return true
    }

    func enable() {
        Task {
            let ready = await session.send("prepare", provider: "apns")
            guard ready == "ready" else {
                session.notice = ready == "web" ? "Accedi su un dispositivo personale e sblocca Aphrodite."
                    : "Avvisi non disponibili sul server."
                return
            }
            guard (try? await UNUserNotificationCenter.current()
                .requestAuthorization(options: [.alert, .sound])) == true else {
                session.notice = "Verifica le autorizzazioni per gli avvisi nelle impostazioni di iOS."
                return
            }
            enabled = true
            session.notice = "Registrazione degli avvisi in corso…"
            register()
        }
    }

    private func register() {
        _ = calls
        UIApplication.shared.registerForRemoteNotifications()
        let registry = PKPushRegistry(queue: .main)
        registry.delegate = self
        registry.desiredPushTypes = [.voIP]
        pushRegistry = registry
    }

    func disable() {
        enabled = false
        pushRegistry?.desiredPushTypes = []
        pushRegistry = nil
        UIApplication.shared.unregisterForRemoteNotifications()
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        tokens.removeAll()
        if let ring = current { finish(ring, .remoteEnded) }
        Task {
            let apns = await session.send("unsubscribe", provider: "apns")
            let voip = await session.send("unsubscribe", provider: "voip")
            session.notice = apns == "done" && voip == "done" ? "Avvisi disattivati."
                : "Avvisi disattivati sul telefono. Esci dalla sessione per revocarli sul server."
        }
    }

    func refresh() {
        guard enabled else { return }
        for (provider, token) in tokens { bind(provider, token) }
    }

    private func bind(_ provider: String, _ token: String) {
        guard enabled else { return }
        tokens[provider] = token
        Task {
            guard enabled, tokens[provider] == token else { return }
            let result = await session.send("subscribe", provider: provider, value: token)
            guard enabled, tokens[provider] == token else { return }
            if result == "other" { disable() }
            else if result == "error" {
                session.notice = "Registrazione avvisi non confermata. Verifica la configurazione."
            } else if result == "done" && provider == "voip" && session.notice == "Registrazione degli avvisi in corso…" {
                session.notice = "Avvisi attivati."
            }
        }
    }

    func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken token: Data) {
        bind("apns", token.map { String(format: "%02x", $0) }.joined())
    }

    func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
        session.notice = "Apple non ha registrato questo dispositivo. Verifica rete e firma dell’app."
    }

    func pushRegistry(_ registry: PKPushRegistry, didUpdate credentials: PKPushCredentials, for type: PKPushType) {
        if type == .voIP { bind("voip", credentials.token.map { String(format: "%02x", $0) }.joined()) }
    }

    func pushRegistry(_ registry: PKPushRegistry, didInvalidatePushTokenFor type: PKPushType) {
        guard type == .voIP, let token = tokens.removeValue(forKey: "voip") else { return }
        Task { _ = await session.send("invalidate", provider: "voip", value: token) }
    }

    func userNotificationCenter(_ center: UNUserNotificationCenter,
                                didReceive response: UNNotificationResponse) async {
        let kind = response.notification.request.content.userInfo["kind"] as? String
        guard enabled else { return }
        session.showWeb()
        guard current == nil, kind != "resume" else { return }
        let busy = try? await session.browser.evaluateJavaScript(
            "!!(document.querySelector('.call-overlay[data-state]') || window.AphroditeRoomVideo?.active())")
        if busy as? Bool != true && current == nil { session.open(kind == "garden" ? "/garden" : "/chat") }
    }

    func application(_ application: UIApplication, didReceiveRemoteNotification payload: [AnyHashable:Any],
                     fetchCompletionHandler completion: @escaping (UIBackgroundFetchResult) -> Void) {
        guard let ring = current, let id = payload["callId"] as? String, ring.id == id else {
            completion(.noData)
            return
        }
        let kind = payload["kind"] as? String
        if kind == "hangup" { finish(ring, .remoteEnded) }
        if kind == "answered" && !ring.answering {
            Task {
                let state = await command("state", ring)
                if !ring.answering && !["preparing", "connecting", "in-call", "reconnecting"].contains(state) {
                    finish(ring, .answeredElsewhere)
                }
                completion(.newData)
            }
        } else { completion(.newData) }
    }

    private final class Ring {
        let uuid = UUID()
        let id, mode: String
        let expires: Double
        var answering = false
        var connected = false

        init(_ payload: [AnyHashable:Any]) {
            id = payload["callId"] as? String ?? ""
            mode = payload["mode"] as? String ?? ""
            expires = Double(payload["expiresAt"] as? String ?? "") ?? 0
        }

        var valid: Bool {
            let remaining = expires - Date().timeIntervalSince1970 * 1000
            return remaining > 0 && remaining <= 300000 && ["video","audio"].contains(mode)
                && id.range(of: #"^[a-zA-Z0-9_-]{1,128}$"#, options: .regularExpression) != nil
        }
    }

    func pushRegistry(_ registry: PKPushRegistry, didReceiveIncomingPushWith payload: PKPushPayload,
                      for type: PKPushType, completion: @escaping () -> Void) {
        guard type == .voIP else { completion(); return }
        let ring = Ring(payload.dictionaryPayload)
        let update = CXCallUpdate()
        update.remoteHandle = CXHandle(type: .generic, value: "Aphrodite")
        update.hasVideo = ring.mode == "video"
        update.supportsGrouping = false
        update.supportsUngrouping = false
        update.supportsHolding = false
        update.supportsDTMF = false
        let kind = payload.dictionaryPayload["kind"] as? String
        let accept = enabled && current == nil && ring.valid && kind == "call"
        if accept { current = ring }
        // Every VoIP push is reported immediately, before WebKit or networking.
        calls.reportNewIncomingCall(with: ring.uuid, update: update) { error in
            DispatchQueue.main.async {
                defer { completion() }
                if error != nil {
                    if self.current === ring { self.current = nil }
                } else if self.current !== ring || !ring.valid {
                    self.calls.reportCall(with: ring.uuid, endedAt: Date(), reason: .failed)
                    if self.current === ring { self.current = nil }
                } else {
                    self.session.showWeb()
                    self.watch(ring)
                }
            }
        }
    }

    private func command(_ action: String, _ ring: Ring) async -> String {
        await session.send(action, value: ring.id, expires: ring.expires, mode: ring.mode)
    }

    private func watch(_ ring: Ring) {
        // Expiry remains independent of a suspended web process.
        let timeout = max(0, ring.expires / 1000 - Date().timeIntervalSince1970)
        DispatchQueue.main.asyncAfter(deadline: .now() + timeout) { [weak self] in
            if !ring.connected { self?.finish(ring, .unanswered) }
        }
        Task {
            while current === ring {
                let state = await command("state", ring)
                guard current === ring else { return }
                if ["connecting", "in-call", "reconnecting"].contains(state) {
                    ring.connected = true
                    if !ring.answering {
                        // This device accepted via the existing browser controls.
                        ring.answering = true
                        let action = CXAnswerCallAction(call: ring.uuid)
                        try? await controller.request(CXTransaction(action: action))
                        guard current === ring else { return }
                    }
                } else if ring.connected && state == "waiting" {
                    finish(ring, .remoteEnded)
                    return
                }
                try? await Task.sleep(nanoseconds: 900_000_000)
            }
        }
    }

    private func finish(_ ring: Ring, _ reason: CXCallEndedReason) {
        guard current === ring else { return }
        calls.reportCall(with: ring.uuid, endedAt: Date(), reason: reason)
        current = nil
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [ring.uuid.uuidString])
    }

    func provider(_ provider: CXProvider, perform action: CXAnswerCallAction) {
        guard let ring = current, ring.uuid == action.callUUID else { action.fail(); return }
        ring.answering = true
        session.showWeb()
        try? AVAudioSession.sharedInstance().setCategory(.playAndRecord, mode: .voiceChat, options: [.allowBluetooth])
        if ring.connected { action.fulfill(); return }
        Task {
            if UIApplication.shared.applicationState != .active {
                let content = UNMutableNotificationContent()
                content.title = "Aphrodite"
                content.body = "Apri Aphrodite per rispondere."
                content.userInfo = ["kind":"resume"]
                let item = UNNotificationRequest(identifier: ring.uuid.uuidString, content: content, trigger: nil)
                try? await UNUserNotificationCenter.current().add(item)
            }
            // Only a matching signed offer on an unlocked, visible page can
            // request media. CallKit may hand control back before SSE resumes.
            var preparing = false
            while current === ring && ring.valid && !action.isComplete {
                let state = await command(preparing ? "state" : "answer", ring)
                guard current === ring && !action.isComplete else { break }
                if state == "preparing" { preparing = true }
                if preparing && state == "waiting" { break }
                if ["connecting", "in-call", "reconnecting"].contains(state) {
                    ring.connected = true
                    action.fulfill()
                    return
                }
                if ["other", "expired", "manual"].contains(state) { break }
                try? await Task.sleep(nanoseconds: 350_000_000)
            }
            if !action.isComplete { action.fail() }
            if preparing && current === ring && !ring.connected { _ = await command("end", ring) }
            finish(ring, .failed)
        }
    }

    func provider(_ provider: CXProvider, perform action: CXEndCallAction) {
        guard let ring = current, ring.uuid == action.callUUID else { action.fail(); return }
        current = nil
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: [ring.uuid.uuidString])
        action.fulfill()
        Task {
            for _ in 0..<12 {
                let result = await command(ring.answering ? "end" : "decline", ring)
                if result != "web" && result != "waiting" { break }
                try? await Task.sleep(nanoseconds: 300_000_000)
            }
        }
    }

    func provider(_ provider: CXProvider, perform action: CXSetMutedCallAction) {
        guard let ring = current, ring.uuid == action.callUUID else { action.fail(); return }
        Task {
            let result = await command(action.isMuted ? "mute" : "unmute", ring)
            if result == "done" { action.fulfill() } else { action.fail() }
        }
    }

    func provider(_ provider: CXProvider, timedOutPerforming action: CXAction) {
        if let action = action as? CXAnswerCallAction, let ring = current, action.callUUID == ring.uuid {
            finish(ring, .failed)
            Task { _ = await command("end", ring) }
        }
    }

    func providerDidReset(_ provider: CXProvider) {
        if let ring = current {
            current = nil
            Task { _ = await command("end", ring) }
        }
    }
}
