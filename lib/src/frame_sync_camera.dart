import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

import 'frame_sync_frame.dart';

/// Current CameraX zoom limits and value.
class FrameSyncZoomState {
  const FrameSyncZoomState({
    required this.minZoomRatio,
    required this.maxZoomRatio,
    required this.zoomRatio,
  });

  final double minZoomRatio;
  final double maxZoomRatio;
  final double zoomRatio;

  factory FrameSyncZoomState.fromMap(Map<dynamic, dynamic> map) {
    return FrameSyncZoomState(
      minZoomRatio: (map['minZoomRatio'] as num).toDouble(),
      maxZoomRatio: (map['maxZoomRatio'] as num).toDouble(),
      zoomRatio: (map['zoomRatio'] as num).toDouble(),
    );
  }
}

/// Controls zoom for a [FrameSyncCamera].
///
/// Attach the same controller to the widget, then call [setZoomRatio].
class FrameSyncCameraController {
  MethodChannel? _channel;

  void _attach(int viewId) {
    _channel = MethodChannel('frame_sync/methods_$viewId');
  }

  void _detach() {
    _channel = null;
  }

  /// Returns the active camera's zoom limits and current zoom ratio.
  Future<FrameSyncZoomState> getZoomState() async {
    final channel = _channel;

    if (channel == null) {
      throw StateError(
        'FrameSyncCamera is not attached yet.',
      );
    }

    final result = await channel.invokeMapMethod<String, dynamic>(
      'getZoomState',
    );

    if (result == null) {
      throw StateError('Camera zoom state is unavailable.');
    }

    return FrameSyncZoomState.fromMap(result);
  }

  /// Sets the optical/digital zoom ratio supported by the active camera.
  ///
  /// The ratio is clamped to the device-reported min/max range.
  Future<FrameSyncZoomState> setZoomRatio(double ratio) async {
    if (!ratio.isFinite || ratio <= 0) {
      throw ArgumentError.value(
        ratio,
        'ratio',
        'Must be a finite positive number.',
      );
    }

    final channel = _channel;

    if (channel == null) {
      throw StateError(
        'FrameSyncCamera is not attached yet.',
      );
    }

    final result = await channel.invokeMapMethod<String, dynamic>(
      'setZoomRatio',
      <String, Object>{'ratio': ratio},
    );

    if (result == null) {
      throw StateError('Camera did not return zoom state.');
    }

    return FrameSyncZoomState.fromMap(result);
  }
}

/// Embeds a native CameraX PreviewView and streams analysis-frame metadata.
///
/// The Android implementation owns its camera session. This is intentional:
/// a separate plugin cannot reliably read the transform metadata of a camera
/// session owned by another plugin.
class FrameSyncCamera extends StatefulWidget {
  const FrameSyncCamera({
    super.key,
    this.lensDirection = FrameSyncLensDirection.front,
    this.onFrame,
    this.onError,
    this.resolution = FrameSyncResolution.medium,
    this.includeImageBytes = false,
    this.controller,
  });

  final FrameSyncLensDirection lensDirection;
  final ValueChanged<FrameSyncFrame>? onFrame;
  final ValueChanged<Object>? onError;
  final FrameSyncResolution resolution;

  /// Sends sampled NV21 frames to Dart for image processing.
  ///
  /// Off by default. When enabled, bytes are sent once every 5 analysis
  /// frames to reduce channel traffic.
  final bool includeImageBytes;

  /// Optional controller for querying and changing camera zoom.
  final FrameSyncCameraController? controller;

  @override
  State<FrameSyncCamera> createState() => _FrameSyncCameraState();
}

enum FrameSyncLensDirection {
  front,
  back,
}

enum FrameSyncResolution {
  low,
  medium,
  high,
}

class _FrameSyncCameraState extends State<FrameSyncCamera> {
  StreamSubscription<dynamic>? _subscription;

  @override
  void dispose() {
    _subscription?.cancel();
    widget.controller?._detach();
    super.dispose();
  }

  void _onPlatformViewCreated(int id) {
    widget.controller?._attach(id);

    _subscription?.cancel();

    _subscription =
        EventChannel('frame_sync/events_$id').receiveBroadcastStream().listen(
      (event) {
        if (!mounted || event is! Map) return;

        widget.onFrame?.call(
          FrameSyncFrame.fromMap(event),
        );
      },
      onError: (Object error) {
        widget.onError?.call(error);
      },
    );
  }

  @override
  Widget build(BuildContext context) {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.android) {
      return const Center(
        child: Text(
          'frame_sync currently supports Android only.',
        ),
      );
    }

    return AndroidView(
      viewType: 'frame_sync/camera',
      creationParams: {
        'lensDirection': widget.lensDirection.name,
        'resolution': widget.resolution.name,
        'includeImageBytes': widget.includeImageBytes,
      },
      creationParamsCodec: const StandardMessageCodec(),
      onPlatformViewCreated: _onPlatformViewCreated,
    );
  }
}
