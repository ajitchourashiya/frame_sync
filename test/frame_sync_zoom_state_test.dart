import 'package:flutter_test/flutter_test.dart';
import 'package:frame_sync/frame_sync.dart';

void main() {
  group('FrameSyncZoomState', () {
    test('parses CameraX zoom state values', () {
      final state = FrameSyncZoomState.fromMap({
        'minZoomRatio': 1.0,
        'maxZoomRatio': 8.0,
        'zoomRatio': 2.5,
      });
      expect(state.minZoomRatio, 1.0);
      expect(state.maxZoomRatio, 8.0);
      expect(state.zoomRatio, 2.5);
    });

    test('preserves fractional zoom ratios', () {
      final state = FrameSyncZoomState.fromMap({
        'minZoomRatio': 1.0,
        'maxZoomRatio': 6.0,
        'zoomRatio': 1.75,
      });
      expect(state.zoomRatio, 1.75);
    });
  });
}
