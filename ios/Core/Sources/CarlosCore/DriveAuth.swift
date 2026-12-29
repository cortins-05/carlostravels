import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(CryptoKit)
import CryptoKit
#else
import Crypto
#endif

/// Keys of this phone: the server's token and Google's refresh token.
public protocol SecretStore: Sendable {
    func read(_ name: String) -> String?
    /// False when it could not be written.
    @discardableResult
    func write(_ name: String, _ value: String?) -> Bool
}

/// The iOS OAuth client of the family's own Google project. It is not a secret.
public enum IOSClientID {
    private static let suffix = ".apps.googleusercontent.com"

    public static func isValid(_ text: String) -> Bool {
        guard text.utf8.count <= 128, text.hasSuffix(suffix) else { return false }
        let parts = text.dropLast(suffix.count).split(separator: "-", maxSplits: 1, omittingEmptySubsequences: false)
        guard parts.count == 2, (1...30).contains(parts[0].count), (1...64).contains(parts[1].count) else { return false }
        return parts[0].utf8.allSatisfy { (0x30...0x39).contains($0) }
            && parts[1].utf8.allSatisfy { (0x30...0x39).contains($0) || (0x61...0x7A).contains($0) }
    }

    /// The URL scheme Google gives an iOS client to come back to the app.
    public static func scheme(_ clientId: String) -> String {
        "com.googleusercontent.apps." + clientId.dropLast(suffix.count)
    }
}

/// OAuth 2 for installed apps with PKCE: no client secret.
public struct OAuthRequest: Sendable {
    public static let scope = "https://www.googleapis.com/auth/drive.file"
    public let clientId: String
    let verifier: String
    let state: String

    /// The account of a group that is already connected: only that one is asked for again.
    private let account: String?

    public init(clientId: String, account: String? = nil) {
        self.init(clientId: clientId, verifier: Self.random(), state: Self.random(), account: account)
    }

    init(clientId: String, verifier: String, state: String, account: String? = nil) {
        self.account = account
        self.clientId = clientId
        self.verifier = verifier
        self.state = state
    }

    /// 32 random bytes as 43 characters.
    static func random() -> String {
        var generator = SystemRandomNumberGenerator()
        return base64URL(Data((0..<32).map { _ in UInt8.random(in: 0...255, using: &generator) }))
    }

    static func base64URL(_ data: Data) -> String {
        data.base64EncodedString().replacingOccurrences(of: "+", with: "-")
            .replacingOccurrences(of: "/", with: "_").replacingOccurrences(of: "=", with: "")
    }

    static func challenge(_ verifier: String) -> String {
        base64URL(Data(SHA256.hash(data: Data(verifier.utf8))))
    }

    public var callbackScheme: String { IOSClientID.scheme(clientId) }
    var redirectURI: String { callbackScheme + ":/oauth2redirect" }

    public var url: URL {
        var components = URLComponents(string: "https://accounts.google.com/o/oauth2/v2/auth")!
        components.queryItems = [
            URLQueryItem(name: "client_id", value: clientId),
            URLQueryItem(name: "redirect_uri", value: redirectURI),
            URLQueryItem(name: "response_type", value: "code"),
            URLQueryItem(name: "scope", value: Self.scope),
            URLQueryItem(name: "code_challenge", value: Self.challenge(verifier)),
            URLQueryItem(name: "code_challenge_method", value: "S256"),
            URLQueryItem(name: "state", value: state),
            // Each group has its own account: the person must be able to choose it every time.
            account.map { URLQueryItem(name: "login_hint", value: $0) }
                ?? URLQueryItem(name: "prompt", value: "select_account"),
        ]
        return components.url!
    }

    /// The code of the answer. Anything that is not the answer to this request is refused.
    public func code(from callback: URL) throws -> String {
        let items = URLComponents(url: callback, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func value(_ name: String) -> String? { items.first { $0.name == name }?.value }
        guard callback.scheme?.lowercased() == callbackScheme, value("state") == state else {
            throw SyncError(.signInNeeded)
        }
        if value("error") == "access_denied" { throw SyncError(.permissionDenied) }
        guard let code = value("code"), !code.isEmpty else { throw SyncError(.signInNeeded) }
        return code
    }
}

/// The refresh token stays in the secret store; access tokens only in memory.
public actor GoogleTokens: TokenProvider {
    public static let refreshName = "googleRefreshToken"
    /// Where this account's refresh token is kept: each group has its own.
    private let name: String
    private let secrets: any SecretStore
    private let http: any HTTPClient
    private let endpoint: URL
    private let clientId: @Sendable () -> String?
    private let now: @Sendable () -> Date
    private var access: (value: String, expires: Date, clientId: String)?

    public init(
        secrets: any SecretStore, name: String = GoogleTokens.refreshName, http: any HTTPClient,
        clientId: @escaping @Sendable () -> String?,
        endpoint: URL = URL(string: "https://oauth2.googleapis.com/token")!,
        now: @escaping @Sendable () -> Date = { Date() }
    ) {
        self.secrets = secrets
        self.name = name
        self.http = http
        self.clientId = clientId
        self.endpoint = endpoint
        self.now = now
    }

    private struct Answer: Decodable {
        let access_token: String?
        let refresh_token: String?
        let expires_in: Int?
        let scope: String?
        let error: String?
    }

    private func post(_ fields: [(String, String)]) async throws -> Answer {
        var allowed = CharacterSet.alphanumerics
        allowed.insert(charactersIn: "-._~")
        var request = URLRequest(url: endpoint)
        request.httpMethod = "POST"
        request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(fields.map {
            "\($0.0)=\($0.1.addingPercentEncoding(withAllowedCharacters: allowed) ?? "")"
        }.joined(separator: "&").utf8)
        let response = try await http.send(request)
        if response.status >= 500 { throw SyncError(.googleUnavailable) }
        guard let answer = try? JSONDecoder().decode(Answer.self, from: response.body) else {
            throw SyncError(.notOurServer)
        }
        if response.status != 200 {
            switch answer.error {
            case "invalid_grant": throw SyncError(.signInNeeded)
            // A client of the wrong type, deleted or mistyped.
            case "invalid_client", "unauthorized_client": throw SyncError(.googleSetup)
            default: throw SyncError(.googleUnavailable)
            }
        }
        return answer
    }

    /// Ends the sign-in the browser started.
    public func finish(_ request: OAuthRequest, callback: URL) async throws {
        let answer = try await post([
            ("client_id", request.clientId), ("code", try request.code(from: callback)),
            ("code_verifier", request.verifier), ("grant_type", "authorization_code"),
            ("redirect_uri", request.redirectURI),
        ])
        // Google lets a person agree to the sign-in and still leave Drive unticked.
        if let scope = answer.scope, !scope.split(separator: " ").contains(Substring(OAuthRequest.scope)) {
            throw SyncError(.permissionDenied)
        }
        guard let token = answer.access_token, let refresh = answer.refresh_token else {
            throw SyncError(.signInNeeded)
        }
        guard secrets.write(name, refresh) else { throw SyncError(.phoneFull) }
        keep(token, answer.expires_in, request.clientId)
    }

    private func keep(_ token: String, _ seconds: Int?, _ clientId: String) {
        access = (token, now().addingTimeInterval(Double(max(0, (seconds ?? 3600) - 60))), clientId)
    }

    public func token() async throws -> String {
        guard let clientId = clientId(), let refresh = secrets.read(name) else {
            throw SyncError(.signInNeeded)
        }
        if let access, access.clientId == clientId, access.expires > now() { return access.value }
        let answer = try await post([
            ("client_id", clientId), ("refresh_token", refresh), ("grant_type", "refresh_token"),
        ])
        guard let token = answer.access_token else { throw SyncError(.signInNeeded) }
        keep(token, answer.expires_in, clientId)
        return token
    }

    public func invalidate(_ token: String) async {
        if access?.value == token { access = nil }
    }

    /// The token was replaced from outside: the access token of the old one is of no use.
    public func clear() { access = nil }

    /// Forgets the account on this phone.
    public func forget() {
        access = nil
        secrets.write(name, nil)
    }
}
