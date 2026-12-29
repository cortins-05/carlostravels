import XCTest

/// Opens the four main screens with sample data and keeps a screenshot of each.
final class ScreenshotTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func capture(_ screen: String, waiting seconds: TimeInterval, dark: Bool = false) {
        let app = launch(screen, dark: dark)
        XCTAssertTrue(app.buttons["tab-\(screen)"].waitForExistence(timeout: 60), "no se abre \(screen)")
        // Pictures and, on the map, tiles load after the screen appears.
        Thread.sleep(forTimeInterval: seconds)
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = dark ? "\(screen)-oscuro" : screen
        attachment.lifetime = .keepAlways
        add(attachment)
        app.terminate()
    }

    @MainActor func testDiario() { capture("diario", waiting: 3) }
    @MainActor func testMapa() { capture("mapa", waiting: 12) }
    @MainActor func testGastos() { capture("gastos", waiting: 2) }
    @MainActor func testRecuerdo() { capture("recuerdo", waiting: 3) }

    /// The breakdown of one expense, one of its lines open, and the totals it feeds.
    @MainActor func testDesglose() { breakdown(dark: false) }

    @MainActor func testDiarioOscuro() { capture("diario", waiting: 3, dark: true) }
    @MainActor func testGastosOscuro() { capture("gastos", waiting: 2, dark: true) }
    @MainActor func testRecuerdoOscuro() { capture("recuerdo", waiting: 3, dark: true) }
    @MainActor func testDesgloseOscuro() { breakdown(dark: true) }

    @MainActor func testGrupos() { groups(dark: false) }
    @MainActor func testGruposOscuro() { groups(dark: true) }

    /// The trips of two groups, "Grupos" and the page of one of them.
    @MainActor private func groups(dark: Bool) {
        let app = launch("viajes", dark: dark, extra: ["-groups"])
        let suffix = dark ? "-oscuro" : ""
        let groups = app.buttons["Grupos"]
        XCTAssertTrue(groups.waitForExistence(timeout: 60), "no se abre la lista de viajes")
        keep(app, "viajes-dos-grupos" + suffix)
        groups.tap()
        let friends = app.buttons["group-Cuadrilla"]
        XCTAssertTrue(friends.waitForExistence(timeout: 10), "no se abre Grupos")
        keep(app, "grupos" + suffix)
        app.swipeUp()
        app.swipeUp()
        keep(app, "grupos-movil" + suffix)
        // Reopened to be back at the top: swiping down would close the sheet.
        app.buttons["Cerrar"].tap()
        XCTAssertTrue(groups.waitForExistence(timeout: 10))
        groups.tap()
        XCTAssertTrue(friends.waitForExistence(timeout: 10), "no se abre Grupos")
        friends.tap()
        XCTAssertTrue(app.buttons["Invitar"].waitForExistence(timeout: 10), "no se abre el grupo")
        keep(app, "grupo" + suffix)
    }

    /// Moves a photo to the next day and finds it there by turning the page.
    @MainActor func testCambiarDia() {
        let app = launch("diario", dark: false)
        let photo = app.buttons.matching(NSPredicate(format: "label ENDSWITH %@", "La torre")).firstMatch
        XCTAssertTrue(photo.waitForExistence(timeout: 60), "no está la foto")
        photo.tap()
        let change = app.buttons["change-day"]
        XCTAssertTrue(change.waitForExistence(timeout: 10), "no está Cambiar día")
        keep(app, "foto-cambiar-dia")
        change.tap()
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", "Día 3")).firstMatch.tap()
        app.buttons["Guardar"].tap()
        let gone = expectation(for: NSPredicate(format: "hittable == false"), evaluatedWith: photo)
        wait(for: [gone], timeout: 10)
        app.swipeLeft()
        let moved = expectation(for: NSPredicate(format: "hittable == true"), evaluatedWith: photo)
        wait(for: [moved], timeout: 10)
        keep(app, "diario-dia-siguiente")
    }

    @MainActor func testCategorias() { categories(dark: false) }
    @MainActor func testCategoriasOscuro() { categories(dark: true) }

    /// The screen of categories, the editor of a new one and a ticket that proposes one.
    @MainActor private func categories(dark: Bool) {
        let app = launch("gastos", dark: dark, extra: ["-categories"])
        let suffix = dark ? "-oscuro" : ""
        let open = app.buttons["categories"]
        XCTAssertTrue(app.buttons["tab-gastos"].waitForExistence(timeout: 60), "no se abre gastos")
        for _ in 0..<4 where !open.isHittable { app.swipeUp() }
        open.tap()
        let new = app.buttons["new-category"]
        XCTAssertTrue(new.waitForExistence(timeout: 10), "no se abre Categorías")
        keep(app, "categorias" + suffix)
        for _ in 0..<4 where !new.isHittable { app.swipeUp() }
        new.tap()
        XCTAssertTrue(app.textFields["category-name"].waitForExistence(timeout: 10), "no se abre el editor")
        keep(app, "categoria-nueva" + suffix)
        app.terminate()

        app.launch()
        let review = app.buttons["Revisar y confirmar"]
        XCTAssertTrue(app.buttons["tab-gastos"].waitForExistence(timeout: 60), "no se abre gastos")
        for _ in 0..<4 where !review.isHittable { app.swipeUp() }
        review.tap()
        let menu = app.buttons["category-menu"]
        for _ in 0..<3 where !menu.isHittable { app.swipeUp() }
        XCTAssertTrue(menu.waitForExistence(timeout: 10), "no se abre el ticket")
        keep(app, "ticket-categoria-nueva" + suffix)
    }

    /// The theme goes in the arguments, which `UserDefaults` reads before what is stored.
    @MainActor private func launch(_ screen: String, dark: Bool, extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-appearance", dark ? "dark" : "light", "-sampleData", "-noAnimations"]
            + extra + ["-screen", screen]
        app.launch()
        return app
    }

    @MainActor private func breakdown(dark: Bool) {
        let app = launch("gastos", dark: dark, extra: ["-breakdown"])
        let suffix = dark ? "-oscuro" : ""
        let expense = app.buttons["expense-Comida en Belém"]
        XCTAssertTrue(expense.waitForExistence(timeout: 60), "no está el gasto")
        app.swipeUp()
        keep(app, "gastos-totales" + suffix)
        app.swipeDown()
        expense.tap()
        let breakdown = app.buttons["breakdown"]
        XCTAssertTrue(breakdown.waitForExistence(timeout: 10), "no está Ver desglose")
        breakdown.tap()
        let line = app.buttons.matching(identifier: "line").firstMatch
        XCTAssertTrue(line.waitForExistence(timeout: 10), "no se abre el desglose")
        keep(app, "desglose" + suffix)
        line.tap()
        keep(app, "desglose-linea" + suffix)
    }

    @MainActor private func keep(_ app: XCUIApplication, _ name: String) {
        Thread.sleep(forTimeInterval: 1)
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
