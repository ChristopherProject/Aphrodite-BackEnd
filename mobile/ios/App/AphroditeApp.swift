import EventKit
import EventKitUI
import SwiftUI
import WebKit

@main
struct AphroditeApp: App {
    @UIApplicationDelegateAdaptor(PhoneAlerts.self) private var alerts
    var body: some Scene {
        WindowGroup { GardenHome(session: alerts.session, alerts: alerts) }
    }
}

private struct AppBrowser: UIViewRepresentable {
    let browser: WKWebView
    func makeUIView(context: Context) -> WKWebView { browser }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

private struct GardenHome: View {
    @ObservedObject var session: Session
    let alerts: PhoneAlerts
    @State private var showAlerts = false
    @State private var showTonight = false
    @Environment(\.scenePhase) private var phase
    private let accent = Color(red: 0.32, green: 0.27, blue: 0.74)

    var body: some View {
        VStack(spacing: 0) {
            if let message = session.notice {
                Text(message).font(.callout).padding().accessibilityAddTraits(.isHeader)
            }
            ZStack {
                AppBrowser(browser: session.browser)
                    .accessibilityHidden(session.page != nil)
                    .allowsHitTesting(session.page == nil)
                if let page = session.page {
                    Color(uiColor: .systemGroupedBackground)
                    if session.waiting {
                        ProgressView("Aggiorno gli incontri…")
                    } else {
                        meetings(page)
                    }
                }
            }
            Divider()
            HStack(spacing: 0) {
                tab("Esplora", "leaf", session.page == .explore) { session.load(.explore) }
                tab("Agenda", "calendar", session.page == .calendar) { session.load(.calendar) }
                tab("Chat", "bubble.left.and.bubble.right", false) { session.open("/chat") }
                tab("Web", "safari", false) { session.open("/garden") }
                tab("Avvisi", "bell", false) { showAlerts = true }
            }
            .padding(.top, 5)
            .background(.bar)
        }
        .tint(accent)
        .confirmationDialog("Avvisi e chiamate tramite Apple su questo dispositivo",
                            isPresented: $showAlerts, titleVisibility: .visible) {
            if alerts.enabled {
                Button("Disattiva", role: .destructive) { alerts.disable() }
            } else {
                Button("Attiva") { alerts.enable() }
            }
        } message: {
            Text("Gli avvisi sono generici. Per rispondere, apri e sblocca Aphrodite.")
        }
        .overlay {
            if phase != .active {
                Color(uiColor: .systemBackground).ignoresSafeArea().overlay {
                    Label("Aphrodite", systemImage: "leaf.fill").font(.title2.bold())
                }
            }
        }
        .onChange(of: phase) { _, value in
            if value != .active { session.showWeb() }
            else { alerts.refresh() }
        }
    }

    private func tab(_ title: String, _ symbol: String, _ selected: Bool,
                     action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: symbol).font(.title3)
                Text(title).font(.caption.weight(.medium))
            }.frame(maxWidth: .infinity, minHeight: 50)
        }
        .foregroundStyle(selected ? Color.indigo : Color.secondary)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    @ViewBuilder private var tonight: some View {
        if let status = session.tonight {
            Text(status).font(.subheadline)
            Button("Disattiva l’avviso di stasera") { session.load(.explore, "tonight", enabled: false) }
        } else {
            Text("Un avviso privato fino a mezzanotte, per ogni zona e interesse. Non prenota posti.")
                .font(.subheadline).foregroundStyle(.secondary)
            Button("Avviso privato per un posto") { showTonight = true }
                .buttonStyle(.borderedProminent)
                .confirmationDialog("Quali posti ti interessano?", isPresented: $showTonight, titleVisibility: .visible) {
                    Button("Anche quelli per chi viene da solo") { session.load(.explore, "tonightSolo", enabled: true) }
                    Button("Solo posti ordinari") { session.load(.explore, "tonight", enabled: true) }
                }
        }
        Button("Filtra per zona e interesse") { session.open("/garden") }
    }

    private func meetings(_ page: Session.Page) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                Text("APHRODITE    /    OPEN GARDEN")
                    .tracking(1).font(.caption.bold()).foregroundStyle(.indigo)
                Text(page == .calendar ? "La tua agenda" : "Esplora")
                    .font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
                Text(page == .calendar ? "Prenotazioni, attese e incontri passati." : "Qualcosa da fare insieme.")
                    .foregroundStyle(.secondary)
                HStack {
                    Button("Aggiorna", systemImage: "arrow.clockwise") { session.load(page) }
                    Spacer()
                    Button("Interessi") { session.open("/garden?view=preferences") }
                    Spacer()
                    Button("Organizza", systemImage: "plus") { session.open("/garden?view=create") }
                }.buttonStyle(.bordered)
                HStack {
                    Button("Persone incontrate") { session.open("/garden?view=met") }
                    Spacer()
                    Button("Gruppi e progetti") { session.open("/garden?view=clubs#gardenClubs") }
                }
                Menu("Altre azioni") {
                    Button("Chi c’è stasera?") { session.open("/garden?view=evening") }
                    Button("Proposta veloce") { session.open("/garden?view=quick") }
                    Button("Il mio profilo") { session.open("/profile") }
                }
                if page == .explore { tonight }
                if session.checkIn {
                    Button("Racconta com’è andata · Facoltativo") { session.open("/garden?view=survey") }
                }
                if session.meetings.isEmpty {
                    ContentUnavailableView(
                        page == .calendar ? "La tua agenda è vuota" : "Nessun incontro in programma",
                        systemImage: "calendar",
                        description: Text(page == .calendar ? "Cerca un incontro in Esplora." : "Attiva un avviso per stasera.")
                    )
                }
                ForEach(session.meetings) { event in
                    MeetingCard(session: session, page: page, event: event)
                }
            }.padding()
        }
    }
}

private struct MeetingCard: View {
    @ObservedObject var session: Session
    let page: Session.Page
    let event: Meeting
    @State private var leave = false
    @State private var solo = false
    @State private var waitSolo = false
    @State private var editCalendar = false

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(event.label).font(.subheadline.bold()).foregroundStyle(.indigo)
            if let reliability = event.reliability {
                Text(reliability).font(.footnote).foregroundStyle(.secondary)
            }
            Text(event.title).font(.title2.bold())
            Text(event.task).fixedSize(horizontal: false, vertical: true)
            Label(event.timing, systemImage: "clock").font(.subheadline)
            Text(event.extra + "  ·  " + event.status).font(.footnote.weight(.medium)).foregroundStyle(.secondary)
            if let next = event.next {
                Text(next).font(.subheadline.bold()).foregroundStyle(.indigo)
            }
            if let booking = event.booking {
                if booking.onlySolo {
                    Label("Solo per chi viene da solo", systemImage: "person")
                } else if booking.soloAvailable {
                    Toggle("Vengo da solo", isOn: $solo)
                }
                let action = event.next == nil ? "Prenota un posto" : "Prenota il prossimo incontro"
                Button(booking.onlySolo ? action + " come singolo" : action) {
                    let single = booking.onlySolo || (booking.soloAvailable && solo)
                    session.load(page, single ? "joinSolo" : "join", id: booking.id)
                }.buttonStyle(.borderedProminent)
            }
            if let wait = event.wait {
                if wait.watching {
                    Text(wait.solo ? "In attesa anche come singolo" : "In attesa di un posto ordinario")
                    Button("Esci dalla lista d’attesa") { session.load(page, "waitlist", id: event.id, enabled: false) }
                } else {
                    if !wait.onlySolo {
                        Toggle("Includi posti per chi viene da solo", isOn: $waitSolo)
                    }
                    Button(wait.onlySolo ? "Avvisami per un posto ordinario" : "Avvisami se si libera un posto") {
                        session.load(page, !wait.onlySolo && waitSolo ? "waitSolo" : "waitlist", id: event.id, enabled: true)
                    }.buttonStyle(.bordered)
                }
            }
            if event.canAttend {
                Button("Entra nel gruppo") { session.load(page, "attend", id: event.id) }
                    .buttonStyle(.borderedProminent)
            }
            if event.joined && event.upcoming {
                Button(event.remind ? "Disattiva promemoria" : "Attiva promemoria") {
                    session.load(page, "reminder", id: event.id, enabled: !event.remind)
                }.buttonStyle(.bordered)
                if let dates = event.calendar {
                    Button("Aggiungi al calendario", systemImage: "calendar.badge.plus") { editCalendar = true }
                        .sheet(isPresented: $editCalendar) {
                            CalendarEditor(title: event.title, dates: dates)
                        }
                }
            }
            if event.joined && event.active && !event.host {
                Button("Libera il posto", role: .destructive) { leave = true }
                    .confirmationDialog("Vuoi lasciare l’incontro?", isPresented: $leave, titleVisibility: .visible) {
                        Button("Lascia", role: .destructive) { session.load(page, "leave", id: event.id) }
                        Button("Resta", role: .cancel) {}
                    }
            }
            Button(event.details, systemImage: "person.2") {
                session.open("/garden?event=" + event.id)
            }
        }
        .controlSize(.large)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(18)
        .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20))
    }
}

// The iOS 17 editor handles calendar selection and saving. The app never reads
// calendars and passes only the public title, broad area and times.
private struct CalendarEditor: UIViewControllerRepresentable {
    let title: String
    let dates: Meeting.Dates
    @Environment(\.dismiss) private var dismiss

    final class Coordinator: NSObject, EKEventEditViewDelegate {
        let dismiss: DismissAction
        init(_ dismiss: DismissAction) { self.dismiss = dismiss }
        func eventEditViewController(_ controller: EKEventEditViewController,
                                     didCompleteWith action: EKEventEditViewAction) {
            dismiss()
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator(dismiss) }

    func makeUIViewController(context: Context) -> EKEventEditViewController {
        let editor = EKEventEditViewController()
        let store = EKEventStore()
        let event = EKEvent(eventStore: store)
        event.title = title
        event.location = dates.area
        event.startDate = Date(timeIntervalSince1970: dates.start / 1000)
        event.endDate = Date(timeIntervalSince1970: dates.end / 1000)
        editor.eventStore = store
        editor.event = event
        editor.editViewDelegate = context.coordinator
        return editor
    }

    func updateUIViewController(_ controller: EKEventEditViewController, context: Context) {}
}
