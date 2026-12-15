"""Synthetic high contrast occlusion check. Run python tools/test_warp_lab.py."""

import unittest

import numpy as np

from warp_lab import warp_rows


class EdgeTest(unittest.TestCase):
    def test_reflection_and_eye_swap(self):
        # A flat background with a dark nearer rectangle. At a depth step
        # the foreground wins on one side and the other side stretches.
        width = 2560
        depth = np.zeros((1, width), np.float32)
        depth[:, 900:1660] = 1
        source = np.repeat((255 * (1 - depth))[:, :, None], 3, axis=2)
        for shift in (0, 7.68, 15.36):
            disp = np.full(width, shift, np.float32)
            left, _ = warp_rows(source, depth, 0, 1, 1, disp, 0.5)
            right, _ = warp_rows(source, depth, 0, 1, -1, disp, 0.5)
            np.testing.assert_allclose(left, right[:, ::-1], atol=0.05)
            if shift == 0:
                np.testing.assert_allclose(left, source)
            else:
                self.assertEqual(left[0, 1660, 0], 0)
                self.assertEqual(right[0, 899, 0], 0)
            for sign, baseline in ((1, left), (-1, right)):
                guarded, _ = warp_rows(source, depth, 0, 1, sign, disp, 0.5, guard=True)
                if not shift:
                    np.testing.assert_allclose(guarded, source)
                else:
                    def mixed(eye):
                        line = eye[0, :, 0]
                        return np.count_nonzero((line > 12) & (line < 243))
                    self.assertLess(mixed(guarded), mixed(baseline))
                    np.testing.assert_allclose(guarded[:, 950:1600], source[:, 950:1600])


if __name__ == "__main__":
    unittest.main()
