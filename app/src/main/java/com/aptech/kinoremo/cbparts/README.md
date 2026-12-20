# CloudBridge base64 parts

CI assembles `part_0.b64` … `part_26.b64` into `CloudBridge.kt` before APK build.

V2 MediaProjection JPEG path requires assembled CloudBridge that calls `CaptureService.latestJpeg()`.
