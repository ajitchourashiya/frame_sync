import 'dart:typed_data';

/// Metadata for one CameraX analysis frame.
///
/// [analysisToPreview] is a row-major 3x3 homogeneous transform represented
/// as 9 doubles. It maps coordinates from the analysis buffer coordinate
/// space into the PreviewView coordinate space when CameraX provides both
/// output transforms. Use [mapPoint] and [mapRect] rather than manually
/// interpreting the matrix.
class FrameSyncFrame {
  const FrameSyncFrame({
    required this.width,
    required this.height,
    required this.rotationDegrees,
    required this.timestamp,
    required this.cropRect,
    required this.analysisToPreview,
    this.imageBytes,
  });

  final int width;
  final int height;
  final int rotationDegrees;
  final int timestamp;

  /// [left, top, right, bottom] in analysis-buffer pixels.
  final List<int> cropRect;

  /// Row-major 3x3 matrix. Empty if the transform was not available.
  final List<double> analysisToPreview;

  /// Optional NV21 image bytes. Available when FrameSyncCamera.includeImageBytes is true.
  final Uint8List? imageBytes;

  /// Maps an analysis-buffer point to PreviewView-local coordinates.
  /// Returns null if the native transform is unavailable or invalid.
  List<double>? mapPoint(double x, double y) {
    if (analysisToPreview.length != 9) return null;
    final m = analysisToPreview;
    final w = m[6] * x + m[7] * y + m[8];
    if (w.abs() < 1e-9) return null;
    return [
      (m[0] * x + m[1] * y + m[2]) / w,
      (m[3] * x + m[4] * y + m[5]) / w,
    ];
  }

  /// Maps an axis-aligned rectangle and returns its preview-space bounding box.
  List<double>? mapRect(double left, double top, double right, double bottom) {
    final points = [
      mapPoint(left, top),
      mapPoint(right, top),
      mapPoint(right, bottom),
      mapPoint(left, bottom),
    ];
    if (points.any((p) => p == null)) return null;
    final xs = points.map((p) => p![0]);
    final ys = points.map((p) => p![1]);
    return [
      xs.reduce((a, b) => a < b ? a : b),
      ys.reduce((a, b) => a < b ? a : b),
      xs.reduce((a, b) => a > b ? a : b),
      ys.reduce((a, b) => a > b ? a : b)
    ];
  }

  factory FrameSyncFrame.fromMap(Map<dynamic, dynamic> map) {
    return FrameSyncFrame(
      width: (map['width'] as num?)?.toInt() ?? 0,
      height: (map['height'] as num?)?.toInt() ?? 0,
      rotationDegrees: (map['rotationDegrees'] as num?)?.toInt() ?? 0,
      timestamp: (map['timestamp'] as num?)?.toInt() ?? 0,
      cropRect: (map['cropRect'] as List? ?? const [])
          .map((e) => (e as num).toInt())
          .toList(),
      analysisToPreview: (map['analysisToPreview'] as List? ?? const [])
          .map((e) => (e as num).toDouble())
          .toList(),
      imageBytes: map['imageBytes'] as Uint8List?,
    );
  }
}
