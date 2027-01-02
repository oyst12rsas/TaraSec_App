import XCTest
@testable import TaraSec

private final class MockServer: URLProtocol {
    static var respond: ((URLRequest) throws -> (Int, String))!
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        do {
            let (status, body) = try Self.respond(request)
            client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: Data(body.utf8))
            client?.urlProtocolDidFinishLoading(self)
        } catch { client?.urlProtocol(self, didFailWithError: error) }
    }
    override func stopLoading() {}
}

@MainActor
final class SubscriberAccountClientTests: XCTestCase {
    private let account = #"{"ok":true,"customer_id":7,"email":"a@example.com","phone":null,"balance_credits":"12.5","sessions":[],"payment":{"enabled":false,"reason":null}}"#

    private func signedIn() async throws -> SubscriberAccountClient {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [MockServer.self]
        let client = SubscriberAccountClient(configuration: configuration, keychainService: "test.\(UUID())")
        let account = self.account
        MockServer.respond = { $0.url!.path.hasSuffix("subscriber-login.php") ? (200, #"{"ok":true,"token":"t1"}"#) : (200, account) }
        try await client.login(identifier: "a@example.com", password: "x")
        XCTAssertEqual(client.account?.balanceCredits, "12.5")
        return client
    }

    func testNetworkAndServerFailuresKeepTheUserSignedIn() async throws {
        let client = try await signedIn()
        defer { client.signOut() }
        MockServer.respond = { _ in throw URLError(.notConnectedToInternet) }
        do { try await client.refresh(); XCTFail("Expected an error") } catch {}
        XCTAssertTrue(client.hasStoredSession())
        MockServer.respond = { _ in (503, #"{"ok":false,"reason":"service_unavailable"}"#) }
        do { try await client.refresh(); XCTFail("Expected an error") } catch { XCTAssertEqual(error.localizedDescription, "service unavailable") }
        XCTAssertTrue(client.hasStoredSession())
        XCTAssertNotNil(client.account)
    }

    func testRejectedSessionSignsOut() async throws {
        let client = try await signedIn()
        MockServer.respond = { _ in (401, #"{"ok":false}"#) }
        do { try await client.refresh(); XCTFail("Expected an error") } catch {}
        XCTAssertFalse(client.hasStoredSession())
        XCTAssertNil(client.account)
    }

    func testIdentityCodeWaitsAndIsUsedOnce() {
        let client = SubscriberAccountClient(keychainService: "test.\(UUID())")
        client.receiveIdentityCallback(URL(string: "tarasec://other?code=no")!)
        XCTAssertNil(client.pendingIdentityCode)
        client.receiveIdentityCallback(URL(string: "tarasec://identity?code=abc")!)
        XCTAssertEqual(client.takeIdentityCode(), "abc")
        XCTAssertNil(client.takeIdentityCode())
    }
}

private final class TestDevice: DeviceAuthenticating {
    var available = true, prompts = 0
    func isAvailable() -> Bool { available }
    func authenticate() async -> Bool { prompts += 1; return true }
}

@MainActor
final class AppLockTests: XCTestCase {
    func testNeedsPasscodeAndLocksAgainAfterBackground() async {
        let device = TestDevice(), lock = AppLock(device: device)
        device.available = false
        await lock.becameActive()
        XCTAssertEqual(lock.state, .needsPasscode)
        device.available = true
        await lock.becameActive()
        XCTAssertEqual(lock.state, .unlocked)
        lock.enteredBackground()
        XCTAssertEqual(lock.state, .locked)
        await lock.becameActive()
        XCTAssertEqual(device.prompts, 2)
    }
}
