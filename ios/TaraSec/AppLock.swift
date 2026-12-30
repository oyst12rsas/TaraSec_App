import LocalAuthentication
import SwiftUI

protocol DeviceAuthenticating {
    /// False when the phone has no passcode.
    func isAvailable() -> Bool
    func authenticate() async -> Bool
}

/// Face ID or Touch ID, with the device passcode as fallback.
struct DeviceAuthenticator: DeviceAuthenticating {
    func isAvailable() -> Bool { LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) }

    func authenticate() async -> Bool {
        (try? await LAContext().evaluatePolicy(.deviceOwnerAuthentication, localizedReason: "Unlock TaraSec")) ?? false
    }
}

@MainActor
final class AppLock: ObservableObject {
    enum State { case locked, needsPasscode, unlocked }
    @Published private(set) var state = State.locked
    private let device: DeviceAuthenticating
    private var promptWhenActive = true
    private var authenticating = false
    private var visit = 0

    init(device: DeviceAuthenticating = DeviceAuthenticator()) { self.device = device }

    /// Asks once per visit. After a cancelled prompt the user taps Unlock instead of being asked in a loop.
    func becameActive() async {
        guard state == .needsPasscode || promptWhenActive else { return }
        await unlock()
    }

    func unlock() async {
        guard state != .unlocked, !authenticating else { return }
        promptWhenActive = false
        guard device.isAvailable() else {
            state = .needsPasscode
            return
        }
        state = .locked
        authenticating = true
        let current = visit
        let success = await device.authenticate()
        authenticating = false
        if success && current == visit { state = .unlocked }
    }

    /// Returning from the background always requires another unlock.
    func enteredBackground() {
        visit += 1
        state = .locked
        promptWhenActive = true
    }
}

struct LockView: View {
    @ObservedObject var lock: AppLock

    var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                Image(systemName: "lock.shield").font(.system(size: 72)).foregroundStyle(.tint).accessibilityHidden(true)
                Text("TaraSec").font(.title.bold())
                if lock.state == .needsPasscode {
                    Text("TaraSec can only be opened on a device with a passcode. Open Settings, choose Face ID & Passcode or Touch ID & Passcode, turn on a passcode, and come back here.")
                        .multilineTextAlignment(.center)
                } else {
                    Text("Unlock to continue.").foregroundStyle(.secondary)
                }
                Button(lock.state == .needsPasscode ? "Try again" : "Unlock") { Task { await lock.unlock() } }
                    .buttonStyle(.borderedProminent)
                    .controlSize(.large)
            }
            .padding(32)
            .padding(.top, 60)
            .frame(maxWidth: 520)
            .frame(maxWidth: .infinity)
        }
    }
}
