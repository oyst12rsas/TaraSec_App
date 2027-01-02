import SwiftUI

@main
struct TaraSecApp: App {
    var body: some Scene {
        WindowGroup { RootView() }
    }
}

struct RootView: View {
    @Environment(\.scenePhase) private var phase
    @StateObject private var lock = AppLock()

    var body: some View {
        Group {
            if lock.state == .unlocked { SubscriberAccountView() } else { LockView(lock: lock) }
        }
        // Handled here because the app is locked when the browser returns the sign-in code.
        .onOpenURL { SubscriberAccountClient.shared.receiveIdentityCallback($0) }
        .onChange(of: phase) { phaseChanged($0) }
        .task { phaseChanged(phase) }
    }

    private func phaseChanged(_ phase: ScenePhase) {
        if phase == .background { lock.enteredBackground() }
        if phase == .active { Task { await lock.becameActive() } }
    }
}
