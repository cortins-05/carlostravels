import Testing

@testable import CarlosCore

@Suite struct InvitationVectors {
    struct File: Decodable {
        struct Valid: Decodable { let name: String; let link: String; let familyId: String; let familyName: String }
        struct Invalid: Decodable { let name: String; let link: String; let error: String }
        struct Build: Decodable { let familyId: String; let familyName: String; let https: String; let app: String }
        let valid: [Valid]
        let invalid: [Invalid]
        let build: [Build]
    }

    @Test func accepted() throws {
        let file = try Vectors.load("invitaciones.json", as: File.self)
        #expect(!file.valid.isEmpty)
        for item in file.valid {
            let family = try? Invitation.parse(item.link)
            #expect(family?.id == item.familyId, "\(item.name)")
            #expect(family.map { Array($0.name.utf8) } == Array(item.familyName.utf8), "\(item.name)")
        }
    }

    @Test func rejected() throws {
        let file = try Vectors.load("invitaciones.json", as: File.self)
        #expect(!file.invalid.isEmpty)
        for item in file.invalid {
            do {
                _ = try Invitation.parse(item.link)
                Issue.record("accepted: \(item.name)")
            } catch {
                #expect(error.rawValue == item.error, "\(item.name)")
            }
        }
    }

    @Test func built() throws {
        let file = try Vectors.load("invitaciones.json", as: File.self)
        for item in file.build {
            let family = Family(id: item.familyId, name: item.familyName)
            #expect(Invitation.webLink(family) == item.https)
            #expect(Invitation.appLink(family) == item.app)
            #expect(try Invitation.parse(item.https) == family)
            #expect(try Invitation.parse(item.app) == family)
        }
    }

    private struct Groups: Decodable {
        struct Link: Decodable {
            let name: String
            let link: String?
            let https: String?
            let app: String?
            let error: String?
            let familyId: String?
            let familyName: String?
            let kind: String?
            let drive: Bool?
            let iosClientId: String?
            let server: String?
            let code: String?
        }
        struct Build: Decodable {
            let familyId: String
            let familyName: String
            let kind: String
            let drive: Bool
            let iosClientId: String?
            let server: String?
            let code: String?
            let https: String
            let app: String
        }
        let valid: [Link]
        let invalid: [Link]
        let build: [Build]
    }

    @Test func kindOfGroup() throws {
        let file = try Vectors.load("invitaciones-grupos.json", as: Groups.self)
        #expect(!file.valid.isEmpty && !file.build.isEmpty)
        for item in file.valid {
            let invite = try Invitation.read(try #require(item.link))
            #expect(invite.family.id == item.familyId && invite.family.name == item.familyName, "\(item.name)")
            #expect(invite.kind.rawValue == item.kind && invite.drive == item.drive, "\(item.name)")
            #expect(invite.iosClientId == item.iosClientId, "\(item.name)")
            #expect(invite.server?.url == item.server && invite.server?.code == item.code, "\(item.name)")
        }
        for item in file.invalid {
            #expect(throws: InvitationError.duplicate) { try Invitation.read(try #require(item.link)) }
        }
        for item in file.build {
            let family = Family(id: item.familyId, name: item.familyName)
            let kind = try #require(GroupKind(rawValue: item.kind))
            let server = item.server.flatMap { url in item.code.map { ServerInvitation(url: url, code: $0) } }
            #expect(Invitation.webLink(
                family, kind: kind, server: server, drive: item.drive, iosClientId: item.iosClientId) == item.https)
            #expect(Invitation.appLink(
                family, kind: kind, server: server, drive: item.drive, iosClientId: item.iosClientId) == item.app)
        }
    }
}
