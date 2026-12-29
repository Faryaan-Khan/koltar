import unittest

from mu_gateway import geo
from tests.fakes import encode_polyline


class GeoTest(unittest.TestCase):
    def test_circle_is_closed_and_has_the_radius(self):
        ring = geo.circle((57.5, -20.16), 25)
        self.assertEqual(ring[0], ring[-1])
        self.assertEqual(len(ring), 9)
        for p in ring[:-1]:
            self.assertAlmostEqual(geo.distance_m((57.5, -20.16), (p[0], p[1])), 25, delta=0.5)

    def test_segment_box_covers_the_segment_with_margin(self):
        a, b = (57.50, -20.16), (57.51, -20.16)
        ring = geo.segment_box(a, b, 25)
        self.assertEqual(len(ring), 5)
        self.assertTrue(geo.point_in_ring((57.505, -20.16), ring))
        self.assertTrue(geo.point_in_ring((57.505, -20.1601), ring))  # about 11 m off the line
        self.assertFalse(geo.point_in_ring((57.505, -20.161), ring))  # about 111 m off
        self.assertTrue(geo.point_in_ring((57.5101, -20.16), ring))  # about 10 m past the end

    def test_zero_length_segment_becomes_a_circle(self):
        self.assertEqual(len(geo.segment_box((57.5, -20.1), (57.5, -20.1), 25)), 9)

    def test_ring_length(self):
        ring = [[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.17]]
        self.assertAlmostEqual(geo.ring_length_m(ring), 2 * 1043 + 2 * 1112, delta=20)

    def test_polyline_round_trip(self):
        points = [(57.4791, -20.2632), (57.4893, -20.2441), (57.4989, -20.1609)]
        decoded = geo.decode_polyline(encode_polyline(points), 6)
        for (x1, y1), (x2, y2) in zip(points, decoded):
            self.assertAlmostEqual(x1, x2, places=6)
            self.assertAlmostEqual(y1, y2, places=6)

    def test_line_touches_ring(self):
        square = [[57.50, -20.16], [57.51, -20.16], [57.51, -20.17], [57.50, -20.17], [57.50, -20.16]]
        crossing = [(57.49, -20.165), (57.52, -20.165)]  # no point inside, crosses both sides
        beside = [(57.49, -20.18), (57.52, -20.18)]
        self.assertTrue(geo.line_touches_ring(crossing, square))
        self.assertFalse(geo.line_touches_ring(beside, square))
        self.assertTrue(geo.line_touches_ring([(57.505, -20.165)], square))
        self.assertFalse(geo.line_touches_ring([], square))


if __name__ == "__main__":
    unittest.main()
