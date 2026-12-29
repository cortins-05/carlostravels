import AVFoundation
import SwiftUI

/// Capture session that hands over the file bytes exactly as the camera produces them.
final class CameraController: NSObject, AVCapturePhotoCaptureDelegate, @unchecked Sendable {
    let session = AVCaptureSession()
    private let output = AVCapturePhotoOutput()
    private let queue = DispatchQueue(label: "camera")
    // Touched only on `queue`.
    private var rotation: AVCaptureDevice.RotationCoordinator?
    private var completion: (@Sendable (Data?, String) -> Void)?
    private var pendingExtension = "jpg"

    /// False when there is no camera or no permission.
    func start() async -> Bool {
        guard await AVCaptureDevice.requestAccess(for: .video) else { return false }
        return await withCheckedContinuation { continuation in
            queue.async { continuation.resume(returning: self.configureAndRun()) }
        }
    }

    private func configureAndRun() -> Bool {
        if session.inputs.isEmpty {
            guard let device = AVCaptureDevice.default(.builtInWideAngleCamera, for: .video, position: .back),
                  let input = try? AVCaptureDeviceInput(device: device)
            else { return false }
            session.beginConfiguration()
            session.sessionPreset = .photo
            guard session.canAddInput(input), session.canAddOutput(output) else {
                session.commitConfiguration()
                return false
            }
            session.addInput(input)
            session.addOutput(output)
            session.commitConfiguration()
            if let largest = device.activeFormat.supportedMaxPhotoDimensions.max(by: { $0.width < $1.width }) {
                output.maxPhotoDimensions = largest
            }
            rotation = AVCaptureDevice.RotationCoordinator(device: device, previewLayer: nil)
        }
        session.startRunning()
        return true
    }

    func stop() {
        queue.async { self.session.stopRunning() }
    }

    func capture(_ completion: @escaping @Sendable (Data?, String) -> Void) {
        queue.async {
            // Every request is answered, or the shutter would stay disabled.
            guard self.completion == nil, self.session.isRunning,
                  let video = self.output.connection(with: .video), video.isEnabled, video.isActive
            else {
                completion(nil, "jpg")
                return
            }
            self.completion = completion
            let hevc = self.output.availablePhotoCodecTypes.contains(.hevc)
            self.pendingExtension = hevc ? "heic" : "jpg"
            let settings = hevc
                ? AVCapturePhotoSettings(format: [AVVideoCodecKey: AVVideoCodecType.hevc])
                : AVCapturePhotoSettings()
            settings.maxPhotoDimensions = self.output.maxPhotoDimensions
            if let angle = self.rotation?.videoRotationAngleForHorizonLevelCapture,
               let connection = self.output.connection(with: .video),
               connection.isVideoRotationAngleSupported(angle) {
                connection.videoRotationAngle = angle
            }
            self.output.capturePhoto(with: settings, delegate: self)
        }
    }

    func photoOutput(_ output: AVCapturePhotoOutput, didFinishProcessingPhoto photo: AVCapturePhoto, error: (any Error)?) {
        let data = error == nil ? photo.fileDataRepresentation() : nil
        queue.async {
            let completion = self.completion
            self.completion = nil
            completion?(data, self.pendingExtension)
        }
    }

    /// Comes last, also when the capture failed before there was any photo to process.
    func photoOutput(
        _ output: AVCapturePhotoOutput, didFinishCaptureFor resolvedSettings: AVCaptureResolvedPhotoSettings,
        error: (any Error)?
    ) {
        queue.async {
            let completion = self.completion
            self.completion = nil
            completion?(nil, self.pendingExtension)
        }
    }
}

private struct CameraPreview: UIViewRepresentable {
    final class PreviewView: UIView {
        override class var layerClass: AnyClass { AVCaptureVideoPreviewLayer.self }
    }

    let session: AVCaptureSession

    func makeUIView(context: Context) -> PreviewView {
        let view = PreviewView()
        if let layer = view.layer as? AVCaptureVideoPreviewLayer {
            layer.session = session
            layer.videoGravity = .resizeAspect
        }
        return view
    }

    func updateUIView(_ uiView: PreviewView, context: Context) {}
}

/// Full screen camera for one shot.
struct CameraView: View {
    let onShot: (Data, String) -> Void
    @Environment(\.dismiss) var dismiss
    @State var camera = CameraController()
    @State var ready: Bool?
    @State var busy = false
    @State var failed = false

    var body: some View {
        ZStack {
            Color.black.ignoresSafeArea()
            if ready == true {
                CameraPreview(session: camera.session).ignoresSafeArea()
            } else if ready == false {
                Text("No se puede usar la cámara. Comprueba el permiso en Ajustes.")
                    .foregroundStyle(.white)
                    .multilineTextAlignment(.center)
                    .padding()
            }
            VStack {
                HStack {
                    Button("Cancelar") { dismiss() }
                        .foregroundStyle(.white)
                        .frame(minWidth: 88, minHeight: 48)
                    Spacer()
                }
                Spacer()
                if failed {
                    Text("No se ha podido hacer la foto").foregroundStyle(.white)
                }
                Button(action: shoot) {
                    Circle().fill(.white).frame(width: 72, height: 72)
                        .overlay { Circle().stroke(.black, lineWidth: 3).padding(6) }
                }
                .disabled(ready != true || busy)
                .accessibilityLabel("Hacer foto")
            }
            .padding()
        }
        .task { ready = await camera.start() }
        .onDisappear { camera.stop() }
    }

    private func shoot() {
        busy = true
        failed = false
        camera.capture { data, ext in
            Task { @MainActor in
                busy = false
                guard let data else {
                    failed = true
                    return
                }
                onShot(data, ext)
                dismiss()
            }
        }
    }
}
