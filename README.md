# frame_sync

Android-first Flutter plugin for obtaining CameraX preview-to-analysis coordinate transforms.

> Early development release (0.1.0). Test on a physical Android device. iOS is not implemented.

## What it does

- Owns a CameraX session (Preview + ImageAnalysis).
- Displays a native `PreviewView`.
- Emits image dimensions, rotation, crop rectangle and a 3x3 analysis-to-preview matrix.
- Provides Dart helpers to map points and rectangles into preview-local coordinates.

Because this plugin owns the CameraX session, it does not attach to a camera session created by the separate `camera` plugin.

## Visual Overview

The following illustrations provide a visual introduction to the plugin's camera workflow and possible integration concepts.

![frame_sync overview](assets/frame_sync_overview.png)

## Features at a glance

![frame_sync features](assets/frame_sync_features.gif)

![frame_sync feature banner](assets/frame_sync_banner.png)

## Demo animations

These animations are illustrative demonstrations of camera preview, face-box tracking and zoom concepts. They are not recordings of a real device session and face detection is not built into `frame_sync`; applications can integrate their own vision or ML solution and use the plugin's coordinate transforms to position overlays.

### Camera preview and zoom concept

![frame_sync camera demo](assets/frame_sync_camera_demo.gif)

<!-- ### Face tracking and overlay alignment concept

![frame_sync face tracking demo](assets/frame_sync_face_tracking.gif) -->

## Install locally

Add to your app's `pubspec.yaml`:

```yaml
dependencies:
  frame_sync:
    path: ../frame_sync
```

Then run:

```bash
flutter pub get
```

Add this to the host Android app's `android/app/src/main/AndroidManifest.xml` if it is not already present:

```xml
<uses-permission android:name="android.permission.CAMERA" />
```

## Basic usage

```dart
import 'package:flutter/material.dart';
import 'package:frame_sync/frame_sync.dart';

class CameraPage extends StatelessWidget {
  const CameraPage({super.key});

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      body: FrameSyncCamera(
        lensDirection: FrameSyncLensDirection.front,
        resolution: FrameSyncResolution.medium,
        onFrame: (frame) {
          final previewPoint = frame.mapPoint(320, 240);
          debugPrint('Mapped point: $previewPoint');
        },
        onError: (error) => debugPrint('FrameSync: $error'),
      ),
    );
  }
}
```

## Important notes

- The host app must request/grant camera permission before creating `FrameSyncCamera` in this initial release. If permission is missing, the plugin requests it and reports an error; recreate the widget after granting permission.
- `analysisToPreview` is empty until CameraX has both analysis and preview output transforms available.
- Matrix coordinates are local to the native PreviewView. If you place Flutter overlays around the platform view, account for the widget's layout offset and size.
- Front-camera mirroring, rotation, zoom and crop behavior must be validated on target devices before relying on this package in production.
- The first release is a prototype. Camera lifecycle, permission UX, device compatibility and transform correctness need further hardening.

## Development

```bash
flutter test
```

Android native implementation uses CameraX. The example directory will be added once the first physical-device smoke test passes.

## Camera zoom control (Android)

```dart
final zoomController = FrameSyncCameraController();

FrameSyncCamera(
  controller: zoomController,
  lensDirection: FrameSyncLensDirection.back,
)

// After the camera view is created:
final state = await zoomController.getZoomState();
print('Zoom: ${state.zoomRatio}x (${state.minZoomRatio}x–${state.maxZoomRatio}x)');

final updated = await zoomController.setZoomRatio(2.0);
print('Applied zoom: ${updated.zoomRatio}x');
```

The requested ratio is clamped to the active camera's CameraX-reported minimum
and maximum. Query `getZoomState()` after camera creation and again after a lens
switch, because front and back cameras can expose different zoom ranges.
This API currently controls the active Android CameraX session only.
