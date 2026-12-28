//! Tracé d'une étape sur la carte : les morceaux des tracés de sa ligne, d'arrêt en arrêt.

use crate::distance_m;

type Point = (f64, f64);

/// Un arrêt plus loin du tracé n'est pas dessus (grandes gares : quais éloignés du centre).
const NEAR_M: f64 = 400.0;
/// Un mètre d'écart à un arrêt compte autant que quatre de tracé.
const OFF_COST: f64 = 4.0;

/// Décode une polyline de Google (précision 1e-5).
pub fn decode(encoded: &str) -> Vec<Point> {
    let mut out = Vec::new();
    let (mut lat, mut lon) = (0i64, 0i64);
    let mut bytes = encoded.bytes();
    let mut next = || -> Option<i64> {
        let (mut v, mut shift) = (0i64, 0);
        loop {
            let b = bytes.next()?.checked_sub(63)? as i64;
            v |= (b & 0x1f) << shift;
            shift += 5;
            if b < 0x20 {
                return Some(if v & 1 != 0 { !(v >> 1) } else { v >> 1 });
            }
            if shift > 40 {
                return None;
            }
        }
    };
    while let (Some(a), Some(b)) = (next(), next()) {
        lat += a;
        lon += b;
        out.push((lat as f64 / 1e5, lon as f64 / 1e5));
    }
    out
}

/// Chemin par `stops` le long des tracés d'une ligne. Entre deux arrêts qu'aucun tracé ne
/// relie : la ligne droite.
pub fn along(shapes: &[Vec<Point>], stops: &[Point]) -> Vec<Point> {
    let shapes: Vec<Shape> = shapes
        .iter()
        .filter(|s| s.len() >= 2)
        .map(|s| Shape::new(s))
        .collect();
    // Passages près de chaque arrêt, une fois par tracé.
    let near: Vec<Vec<Vec<Pass>>> = shapes
        .iter()
        .map(|s| stops.iter().map(|&p| s.passes(p)).collect())
        .collect();
    let mut out: Vec<Point> = Vec::new();
    for i in 0..stops.len().saturating_sub(1) {
        let (a, b) = (stops[i], stops[i + 1]);
        let limit = distance_m(a, b) * 3.0 + 3000.0;
        let best = shapes
            .iter()
            .zip(&near)
            .flat_map(|(s, near)| {
                near[i]
                    .iter()
                    .flat_map(move |x| near[i + 1].iter().map(move |y| (s, *x, *y)))
            })
            .filter(|(_, x, y)| x.at != y.at && (x.at - y.at).abs() <= limit)
            .map(|(s, x, y)| ((x.off + y.off) * OFF_COST + (x.at - y.at).abs(), s, x, y))
            .min_by(|p, q| p.0.total_cmp(&q.0));
        match best {
            Some((_, s, x, y)) => s.cut(x, y, &mut out),
            None => out.extend([a, b]),
        }
    }
    out.dedup();
    if out.is_empty() { stops.to_vec() } else { out }
}

struct Shape<'a> {
    points: &'a [Point],
    /// Distance depuis le début, à chaque point.
    along: Vec<f64>,
}

/// Passage du tracé près d'un arrêt.
#[derive(Clone, Copy)]
struct Pass {
    point: Point,
    /// Distance depuis le début du tracé.
    at: f64,
    /// Écart à l'arrêt.
    off: f64,
}

impl<'a> Shape<'a> {
    fn new(points: &'a [Point]) -> Self {
        let mut along = vec![0.0];
        for w in points.windows(2) {
            along.push(along[along.len() - 1] + distance_m(w[0], w[1]));
        }
        Shape { points, along }
    }

    /// Un passage par approche : une boucle ou un aller-retour en a plusieurs.
    fn passes(&self, p: Point) -> Vec<Pass> {
        let mut out: Vec<Pass> = Vec::new();
        let mut close = false;
        let k = p.0.to_radians().cos();
        // Écart minimal en degrés de latitude, pour ne mesurer que les segments voisins.
        let reach = NEAR_M / 100_000.0;
        for (i, w) in self.points.windows(2).enumerate() {
            let (a, b) = (w[0], w[1]);
            let apart = |p: f64, a: f64, b: f64| (a.min(b) - p).max(p - a.max(b));
            if apart(p.0, a.0, b.0) > reach || apart(p.1, a.1, b.1) * k > reach {
                close = false;
                continue;
            }
            let (dy, dx) = (b.0 - a.0, (b.1 - a.1) * k);
            let n = dy * dy + dx * dx;
            let t = if n > 0.0 {
                (((p.0 - a.0) * dy + (p.1 - a.1) * k * dx) / n).clamp(0.0, 1.0)
            } else {
                0.0
            };
            let point = (a.0 + (b.0 - a.0) * t, a.1 + (b.1 - a.1) * t);
            let pass = Pass {
                point,
                at: self.along[i] + (self.along[i + 1] - self.along[i]) * t,
                off: distance_m(p, point),
            };
            if pass.off > NEAR_M {
                close = false;
                continue;
            }
            match out.last_mut().filter(|_| close) {
                Some(last) if pass.off < last.off => *last = pass,
                Some(_) => {}
                None => out.push(pass),
            }
            close = true;
        }
        out
    }

    fn cut(&self, from: Pass, to: Pass, out: &mut Vec<Point>) {
        let (low, high) = (from.at.min(to.at), from.at.max(to.at));
        let first = self.along.partition_point(|&d| d <= low);
        let last = self.along.partition_point(|&d| d < high).max(first);
        out.push(from.point);
        let inside = &self.points[first..last];
        if from.at < to.at {
            out.extend(inside);
        } else {
            out.extend(inside.iter().rev());
        }
        out.push(to.point);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Un détour par le nord entre deux arrêts, puis tout droit vers l'est.
    fn shape() -> Vec<Point> {
        vec![
            (47.0, 2.0),
            (47.01, 2.0),
            (47.01, 2.02),
            (47.0, 2.02),
            (47.0, 2.05),
        ]
    }

    #[test]
    fn suit_le_trace_dans_les_deux_sens() {
        let stops = [(47.0, 2.0), (47.0, 2.02), (47.0001, 2.04)];
        let there = along(&[shape()], &stops);
        assert_eq!(there[..4], shape()[..4]);
        assert!((there[there.len() - 1].1 - 2.04).abs() < 1e-6);
        let back: Vec<Point> = stops.iter().rev().copied().collect();
        let mut back = along(&[shape()], &back);
        back.reverse();
        assert_eq!(back, there);
    }

    #[test]
    fn ligne_droite_sans_trace_proche() {
        let stops = [(48.0, 2.0), (48.1, 2.1)];
        assert_eq!(along(&[shape()], &stops), stops);
        assert_eq!(along(&[], &stops), stops);
        // Un seul arrêt sur le tracé : le reste tout droit, sans trou.
        let stops = [(47.0, 2.0), (47.0, 2.02), (47.2, 2.3)];
        let path = along(&[shape()], &stops);
        assert_eq!(path[path.len() - 1], stops[2]);
        assert!(path.contains(&(47.01, 2.0)));
    }

    #[test]
    fn decode_une_polyline() {
        assert_eq!(
            decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@"),
            [(38.5, -120.2), (40.7, -120.95), (43.252, -126.453)]
        );
        assert!(decode("\u{1}").is_empty());
    }
}
