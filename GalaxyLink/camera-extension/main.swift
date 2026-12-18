import CoreMediaIO
import Foundation

let cameraProvider = CameraProvider()
CMIOExtensionProvider.startService(provider: cameraProvider.provider)
CFRunLoopRun()
