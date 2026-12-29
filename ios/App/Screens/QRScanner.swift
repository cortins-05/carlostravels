import AVFoundation
import SwiftUI
import Vision
import VisionKit

/// Reads one QR code with the camera and hands over its text.
struct QRScanner: View {
    let found: (String) -> Void
    @Environment(\.dismiss) var dismiss
    @State var ready: Bool?

    var body: some View {
        ZStack(alignment: .topLeading) {
            Color.black.ignoresSafeArea()
            if ready == true {
                Scanner { text in
                    dismiss()
                    found(text)
                }
                .ignoresSafeArea()
            } else if ready == false {
                Text("No se puede escanear. Comprueba el permiso de la cámara en Ajustes, o pega el enlace.")
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.center)
                    .padding()
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            Button("Cancelar") { dismiss() }
                .frame(minWidth: 96, minHeight: 48)
                .foregroundStyle(Theme.teal)
                .background(.white, in: Capsule())
                .padding()
        }
        .task {
            let allowed = await AVCaptureDevice.requestAccess(for: .video)
            ready = allowed && DataScannerViewController.isSupported && DataScannerViewController.isAvailable
        }
    }
}

private struct Scanner: UIViewControllerRepresentable {
    let found: (String) -> Void

    final class Coordinator: NSObject, DataScannerViewControllerDelegate {
        var found: ((String) -> Void)?

        func dataScanner(
            _ dataScanner: DataScannerViewController, didAdd addedItems: [RecognizedItem],
            allItems: [RecognizedItem]
        ) {
            for case .barcode(let barcode) in addedItems {
                guard let text = barcode.payloadStringValue, let report = found else { continue }
                found = nil
                dataScanner.stopScanning()
                report(text)
                return
            }
        }
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(
            recognizedDataTypes: [.barcode(symbologies: [.qr])], isHighlightingEnabled: true)
        scanner.delegate = context.coordinator
        context.coordinator.found = found
        return scanner
    }

    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {
        if context.coordinator.found != nil, !scanner.isScanning { try? scanner.startScanning() }
    }

    static func dismantleUIViewController(_ scanner: DataScannerViewController, coordinator: Coordinator) {
        scanner.stopScanning()
    }
}
