import 'package:flutter_test/flutter_test.dart';
import 'package:frame_sync/frame_sync.dart';

void main() {
  test('maps a point with identity transform', () {
    const frame = FrameSyncFrame(
      width: 640,
      height: 480,
      rotationDegrees: 0,
      timestamp: 1,
      cropRect: [0, 0, 640, 480],
      analysisToPreview: [1, 0, 0, 0, 1, 0, 0, 0, 1],
    );
    expect(frame.mapPoint(12, 34), [12, 34]);
  });

  test('maps rectangle with identity transform', () {
    const frame = FrameSyncFrame(
      width: 640,
      height: 480,
      rotationDegrees: 0,
      timestamp: 1,
      cropRect: [0, 0, 640, 480],
      analysisToPreview: [1, 0, 0, 0, 1, 0, 0, 0, 1],
    );
    expect(frame.mapRect(10, 20, 30, 40), [10, 20, 30, 40]);
  });
}

