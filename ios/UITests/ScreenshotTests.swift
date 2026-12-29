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
}
