import XCTest

/// Opens the four main screens with sample data and keeps a screenshot of each.
final class ScreenshotTests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func capture(_ screen: String, waiting seconds: TimeInterval) {
        let app = XCUIApplication()
        app.launchArguments = ["-sampleData", "-noAnimations", "-screen", screen]
        app.launch()
        XCTAssertTrue(app.buttons["tab-\(screen)"].waitForExistence(timeout: 60), "no se abre \(screen)")
        // Pictures and, on the map, tiles load after the screen appears.
        Thread.sleep(forTimeInterval: seconds)
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = screen
        attachment.lifetime = .keepAlways
        add(attachment)
        app.terminate()
    }

    @MainActor func testDiario() { capture("diario", waiting: 3) }
    @MainActor func testMapa() { capture("mapa", waiting: 12) }
    @MainActor func testGastos() { capture("gastos", waiting: 2) }
    @MainActor func testRecuerdo() { capture("recuerdo", waiting: 3) }

    /// The breakdown of one expense, one of its lines open, and the totals it feeds.
    @MainActor func testDesglose() {
        let app = XCUIApplication()
        app.launchArguments = ["-sampleData", "-noAnimations", "-breakdown", "-screen", "gastos"]
        app.launch()
        let expense = app.buttons["expense-Comida en Belém"]
        XCTAssertTrue(expense.waitForExistence(timeout: 60), "no está el gasto")
        app.swipeUp()
        keep(app, "gastos-totales")
        app.swipeDown()
        expense.tap()
        let breakdown = app.buttons["breakdown"]
        XCTAssertTrue(breakdown.waitForExistence(timeout: 10), "no está Ver desglose")
        breakdown.tap()
        let line = app.buttons.matching(identifier: "line").firstMatch
        XCTAssertTrue(line.waitForExistence(timeout: 10), "no se abre el desglose")
        keep(app, "desglose")
        line.tap()
        keep(app, "desglose-linea")
    }

    @MainActor private func keep(_ app: XCUIApplication, _ name: String) {
        Thread.sleep(forTimeInterval: 1)
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}
