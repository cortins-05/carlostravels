import CarlosCore
import CarlosStore
import Foundation

extension Problem {
    var spanish: String { spanish(.family) }

    /// The same words as on Android, about a family or about a group of friends.
    func spanish(_ group: GroupKind) -> String {
        let friends = group == .friends
        return switch self {
        case .noInternet: "Sin conexión. Se enviará solo cuando vuelva."
        case .unreachable: "No se llega al servicio. Comprueba que el servidor está encendido y la dirección y el puerto son correctos."
        case .badAddress: "Ese nombre no existe. Revisa la dirección."
        case .badCertificate: "El certificado del servidor no es válido. Revisa el dominio, el certificado y la fecha del móvil."
        case .notOurServer: "Ha contestado otra cosa. Si es la wifi de un hotel, abre el navegador e inicia sesión; si no, revisa la dirección."
        case .serverError: "El servicio ha fallado. Se volverá a intentar."
        case .rateLimited: "Demasiados intentos seguidos. Espera un minuto."
        case .waitingWifi: "Los originales esperan a que haya wifi."
        case .clock: "Hay cambios con fecha del futuro esperando. Revisa la fecha y la hora de los móviles."
        case .appTooOld: "El servidor es más nuevo que la app. Actualiza Carlos Travels."
        case .badCode: "El código no vale: está mal escrito, caducado o ya usado. Pide otro."
        case .badRequest: "El servidor no ha entendido la petición. Puede que haya que actualizarlo."
        case .needsFamily:
            friends
                ? "Este código crea el grupo en el servidor: úsalo desde la página del grupo que quieras guardar ahí."
                : "Este código crea la familia en el servidor: úsalo desde la página de la familia que quieras guardar ahí."
        case .familyExists: "\(friends ? "Ese grupo" : "Esa familia") ya está en el servidor. Pide una invitación a otro móvil."
        case .deviceExists: "Este móvil ya está dado de alta. Quítale el acceso desde otro móvil y vuelve a invitarlo."
        case .tooManyDevices: "\(friends ? "El grupo" : "La familia") ya tiene el máximo de móviles. Quita el acceso a alguno."
        case .unauthorized: "El servidor ya no reconoce este móvil. Pide una invitación nueva."
        case .signInNeeded: "Hay que volver a entrar con la cuenta de Google \(group.ofThe)."
        case .permissionDenied: "No hay permiso para eso. Entra con la cuenta \(group.ofThe) y acepta el acceso."
        case .apiDisabled: "La API de Drive no está activada en el proyecto. Actívala y espera unos minutos."
        case .googleSetup: "Google no reconoce esta app. Revisa que el ID de cliente sea el de un cliente iOS con este identificador."
        case .googleUnavailable: "Google no ha respondido. Vuelve a probar."
        case .noSpace: "No queda espacio allí. Libera sitio o amplía la cuota."
        case .tooLarge: "Hay un archivo o un texto demasiado grande para enviarlo. El resto sí se envía."
        case .conflict: "Hay una foto distinta con el mismo nombre allí. El resto sí se envía."
        case .corrupt: "Un archivo llegó dañado. Se volverá a intentar."
        case .phoneFull: "No queda sitio en este móvil."
        case .unknown: "Algo ha fallado. Se volverá a intentar."
        }
    }
}

func fileSizeText(_ bytes: Int64) -> String { bytes.formatted(.byteCount(style: .file)) }

extension ConnectionState {
    var place: String {
        switch kind {
        case .local: "Solo en este móvil"
        case .drive: account.map { "Con Google Drive de \($0)" } ?? "Con Google Drive"
        case .server: "Con vuestro servidor \(ServerAddress.host(server ?? ""))"
        }
    }

    var pendingText: String? {
        pending > 0 ? (pending == 1 ? "1 cosa por subir" : "\(pending) cosas por subir") : nil
    }

    var summary: String {
        if kind == .local { return "Solo en este móvil" }
        let head: String? =
            if !online { "Sin conexión" }
            else if syncing { "Sincronizando…" }
            else if let problem, !problem.isTemporary { "Hay que mirar una cosa" }
            else if pending == 0, lastSync != nil, problem == nil { "Todo subido" }
            else { nil }
        if let head, let pendingText { return "\(head) · \(pendingText)" }
        return head ?? pendingText ?? "Todavía no se ha sincronizado."
    }

    func details(_ group: GroupKind) -> [String] {
        var lines: [String] = []
        if let lastSync {
            let date = Date(timeIntervalSince1970: Double(lastSync) / 1000)
            lines.append("Última sincronización: \(date.formatted(date: .abbreviated, time: .shortened))")
        }
        if let used {
            if let quota {
                lines.append("Ocupa \(fileSizeText(used)) de \(fileSizeText(quota)).")
            } else {
                lines.append("Ocupa \(fileSizeText(used)) en total.")
            }
        }
        if needsUpdate {
            lines.append("Algún móvil \(group.ofThe) tiene una versión más nueva: actualiza la app para ver sus cambios.")
        }
        return lines
    }
}
