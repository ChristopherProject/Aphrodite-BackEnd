import SwiftUI
import WebKit

@main
struct AphroditeApp: App {
    var body: some Scene {
        WindowGroup { GardenHome() }
    }
}

private struct AppBrowser: UIViewRepresentable {
    let browser: WKWebView
    func makeUIView(context: Context) -> WKWebView { browser }
    func updateUIView(_ uiView: WKWebView, context: Context) {}
}

private struct GardenHome: View {
    @StateObject private var session = Session()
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
            }
            .padding(.top, 5)
            .background(.bar)
        }
        .tint(accent)
        .overlay {
            if phase != .active {
                Color(uiColor: .systemBackground).ignoresSafeArea().overlay {
                    Label("Aphrodite", systemImage: "leaf.fill").font(.title2.bold())
                }
            }
        }
        .onChange(of: phase) { _, value in
            if value != .active { session.showWeb() }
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

    private func meetings(_ page: Session.Page) -> some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 16) {
                Text("APHRODITE    /    OPEN GARDEN")
                    .tracking(1).font(.caption.bold()).foregroundStyle(.indigo)
                Text(page == .calendar ? "La tua agenda" : "Esplora")
                    .font(.largeTitle.bold()).accessibilityAddTraits(.isHeader)
                Text(page == .calendar ? "Incontri prenotati e passati." : "Qualcosa da fare insieme.")
                    .foregroundStyle(.secondary)
                HStack {
                    Button("Aggiorna", systemImage: "arrow.clockwise") { session.load(page) }
                    Spacer()
                    Button("Interessi") { session.open("/garden?view=preferences") }
                    Spacer()
                    Button("Organizza", systemImage: "plus") { session.open("/garden") }
                }.buttonStyle(.bordered)
                if session.checkIn {
                    Button("Racconta com’è andata · Facoltativo") { session.open("/garden") }
                }
                if session.meetings.isEmpty {
                    ContentUnavailableView(
                        page == .calendar ? "La tua agenda è vuota" : "Nessun incontro in programma",
                        systemImage: "calendar",
                        description: Text(page == .calendar ? "Cerca un incontro in Esplora." : "Proponi tu una serata.")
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

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(event.label).font(.subheadline.bold()).foregroundStyle(.indigo)
            Text(event.title).font(.title2.bold())
            Text(event.task).fixedSize(horizontal: false, vertical: true)
            Label(event.timing, systemImage: "clock").font(.subheadline)
            Text(event.extra + "  ·  " + event.status).font(.footnote.weight(.medium)).foregroundStyle(.secondary)
            if event.canBook {
                Button("Prenota un posto") { session.load(page, "join", id: event.id) }
                    .buttonStyle(.borderedProminent)
            }
            if event.canAttend {
                Button("Entra nel gruppo") { session.load(page, "attend", id: event.id) }
                    .buttonStyle(.borderedProminent)
            }
            if event.joined && event.upcoming {
                Button(event.remind ? "Disattiva promemoria" : "Attiva promemoria") {
                    session.load(page, "reminder", id: event.id, enabled: !event.remind)
                }.buttonStyle(.bordered)
                if !event.host {
                    Button("Libera il posto", role: .destructive) { leave = true }
                        .confirmationDialog("Vuoi lasciare l’incontro?", isPresented: $leave, titleVisibility: .visible) {
                            Button("Lascia", role: .destructive) { session.load(page, "leave", id: event.id) }
                            Button("Resta", role: .cancel) {}
                        }
                }
            }
            Button("Dettagli e partecipanti", systemImage: "person.2") {
                session.open("/garden?event=" + event.id)
            }
        }
        .controlSize(.large)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(18)
        .background(Color(uiColor: .secondarySystemGroupedBackground), in: RoundedRectangle(cornerRadius: 20))
    }
}
