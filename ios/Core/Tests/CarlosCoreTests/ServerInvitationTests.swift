import Testing

@testable import CarlosCore

@Suite struct ServerInvitationVectors {
    struct File: Decodable {
        struct Valid: Decodable {
            let name, link, familyId, familyName: String
            let server, code, iosClientId: String?
            let drive: Bool?
        }
        struct Invalid: Decodable { let name, link, error: String }
        struct Build: Decodable {
            let familyId, familyName, https, app: String
            let server, code, iosClientId: String?
            let drive: Bool?
        }
        let valid: [Valid]
        let invalid: [Invalid]
        let build: [Build]
    }

    @Test(arguments: ["invitaciones-v2.json", "invitaciones-ios.json"])
    func vectors(_ name: String) throws {
        let file = try Vectors.load(name, as: File.self)
        #expect(!file.valid.isEmpty && !file.invalid.isEmpty)
        for item in file.valid {
            let invite = try Invitation.read(item.link)
            #expect(invite.family == Family(id: item.familyId, name: item.familyName), "\(item.name)")
            #expect(invite.server?.url == item.server, "\(item.name)")
            #expect(invite.server?.code == item.code, "\(item.name)")
            #expect(invite.drive == (item.drive ?? false), "\(item.name)")
            #expect(invite.iosClientId == item.iosClientId, "\(item.name)")
        }
        for item in file.invalid {
            do {
                _ = try Invitation.read(item.link)
                Issue.record("accepted: \(item.name)")
            } catch {
                #expect(error.rawValue == item.error, "\(item.name)")
            }
        }
        for item in file.build {
            let family = Family(id: item.familyId, name: item.familyName)
            let server = item.server.flatMap { url in item.code.map { ServerInvitation(url: url, code: $0) } }
            // Vectors of Android carry no `drive` in a build with `iosClientId`.
            let drive = item.drive ?? (item.iosClientId != nil)
            #expect(Invitation.webLink(family, server: server, drive: drive, iosClientId: item.iosClientId) == item.https)
            #expect(Invitation.appLink(family, server: server, drive: drive, iosClientId: item.iosClientId) == item.app)
        }
    }

    @Test func typedAddresses() {
        #expect(ServerAddress.normalise(" Casa.Ejemplo.es:443/ ") == "https://casa.ejemplo.es")
        #expect(ServerAddress.normalise("HTTPS://casa.ejemplo.es:08443") == "https://casa.ejemplo.es:8443")
        for bad in ["http://casa.ejemplo.es", "192.168.1.2", "casa", "yo@casa.ejemplo.es", "casa.ejemplo.es/x"] {
            #expect(ServerAddress.normalise(bad) == nil, "\(bad)")
        }
    }
}
