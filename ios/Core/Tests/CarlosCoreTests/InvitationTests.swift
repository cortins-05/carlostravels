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

    @Test func joinEffect() {
        let home = Family(id: "a", name: "Casa")
        let other = Family(id: "b", name: "Otra")
        #expect(JoinEffect.of(Family(id: "a", name: "Renamed"), current: home, hasTrips: true) == .alreadyMember)
        #expect(JoinEffect.of(home, current: nil, hasTrips: false) == .join(current: nil, sharesTrips: false))
        #expect(JoinEffect.of(home, current: nil, hasTrips: true) == .join(current: nil, sharesTrips: true))
        #expect(JoinEffect.of(home, current: other, hasTrips: false) == .join(current: other, sharesTrips: true))
    }
}
