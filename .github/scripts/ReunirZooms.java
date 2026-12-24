// Dans ce paquet : l'encodeur MLT de Planetiler n'est pas public.
package com.onthegomap.planetiler.archive;

import com.onthegomap.planetiler.FeatureMerge;
import com.onthegomap.planetiler.VectorTile;
import com.onthegomap.planetiler.config.Arguments;
import com.onthegomap.planetiler.config.PlanetilerConfig;
import com.onthegomap.planetiler.geo.GeometryType;
import com.onthegomap.planetiler.pmtiles.ReadablePmtiles;
import com.onthegomap.planetiler.stats.Stats;
import com.onthegomap.planetiler.util.Gzip;
import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.locationtech.jts.algorithm.Area;
import org.locationtech.jts.algorithm.Orientation;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.LinearRing;
import org.locationtech.jts.geom.Polygon;
import org.locationtech.jts.geom.PrecisionModel;
import org.locationtech.jts.geom.util.AffineTransformation;
import org.locationtech.jts.index.strtree.STRtree;
import org.locationtech.jts.operation.buffer.BufferOp;
import org.locationtech.jts.operation.buffer.BufferParameters;
import org.locationtech.jts.operation.overlayng.OverlayNGRobust;
import org.locationtech.jts.precision.GeometryPrecisionReducer;
import org.locationtech.jts.simplify.TopologyPreservingSimplifier;

/**
 * Réunit les zooms 13 et 14 de la carte : les rues n'y sont plus enregistrées deux fois.
 *
 * ReunirZooms <carte.pmtiles, tuiles MVT> <sortie>
 *
 * Quatre tuiles de zoom 14 deviennent leur tuile de zoom 13, avec tout leur contenu, que
 * MapLibre agrandit au-delà. Les bâtiments deviennent des blocs à plat ({@link #blocks}). Même grille de 4096 pas : environ 0,8 m sur le terrain. Les
 * zooms 0 à 12 ne changent pas. Sortie : une suite de tuiles MLT « zoom, x, y, taille
 * (4 octets chacun), données », lue par decouper-carte.py.
 */
public class ReunirZooms {

  /** Seules données lues par le style Liberty ; couches et champs absents d'ici sont retirés. */
  static final Map<String, Set<String>> KEEP = Map.ofEntries(
    keep("landuse", "class"), keep("landcover", "class"), keep("park", "class"), keep("aeroway", "class"),
    keep("water", "brunnel"), keep("waterway", "brunnel class name name:latin name:nonlatin name_en"),
    keep("water_name", "name name:latin name:nonlatin name_en"),
    keep("transportation", "brunnel class oneway ramp"),
    keep("transportation_name", "class network ref ref_length name name:latin name:nonlatin name_en"),
    keep("building", ""),
    keep("boundary", "admin_level claimed_by disputed maritime"),
    keep("poi", "class rank subclass name name:latin name:nonlatin name_en"),
    keep("aerodrome_label", "iata name name:latin name:nonlatin name_en"),
    keep("place", "capital class rank name name:latin name:nonlatin name_en"));

  static final GeometryFactory GF = new GeometryFactory();
  static final PrecisionModel GRID = new PrecisionModel(16);
  /** Débord des tuiles, en unités de 1/256 de tuile, comme Planetiler. */
  static final double BUFFER = 4;

  static Map.Entry<String, Set<String>> keep(String layer, String attrs) {
    return Map.entry(layer, Set.of(attrs.split(" ")));
  }

  record Out(int z, int x, int y, byte[] data) {}

  public static void main(String[] args) throws Exception {
    var config = PlanetilerConfig.from(Arguments.of("tile_format", "mlt", "tile_compression", "none"));
    var encoder = ThreadLocal.withInitial(TileEncoder.factory(config, Stats.inMemory()));
    long count = 0;
    try (var in = ReadablePmtiles.newReadFromFile(Path.of(args[0]));
      var tiles = in.getAllTiles();
      var out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(args[1])))) {
      // PMTiles range les tuiles par zoom puis selon une courbe de Hilbert : les quatre
      // tuiles d'un même parent se suivent.
      var batch = new ArrayList<List<Tile>>();
      while (tiles.hasNext()) {
        var t = tiles.next();
        var c = t.coord();
        if (c.z() == 13) continue;
        var last = batch.isEmpty() ? null : batch.getLast();
        boolean sibling = c.z() == 14 && last != null && last.getFirst().coord().z() == 14
          && last.getFirst().coord().x() >> 1 == c.x() >> 1 && last.getFirst().coord().y() >> 1 == c.y() >> 1;
        if (!sibling) {
          if (batch.size() >= 2000) {
            count += write(batch, encoder, out);
            batch.clear();
          }
          last = new ArrayList<>();
          batch.add(last);
        }
        last.add(t);
      }
      count += write(batch, encoder, out);
    }
    System.out.println(count + " tuiles");
  }

  static int write(List<List<Tile>> batch, ThreadLocal<TileEncoder> encoder, DataOutputStream out) throws Exception {
    var done = batch.parallelStream().map(group -> {
      try {
        var c = group.getFirst().coord();
        var features = c.z() == 14 ? join(group) : read(group.getFirst());
        var byLayer = new LinkedHashMap<String, List<VectorTile.Feature>>();
        for (var f : features) byLayer.computeIfAbsent(f.layer(), k -> new ArrayList<>()).add(f);
        var tile = new VectorTile();
        for (var e : byLayer.entrySet()) tile.addLayerFeatures(e.getKey(), c.z() == 14 ? mend(e.getKey(), e.getValue()) : e.getValue());
        int up = c.z() == 14 ? 1 : 0;
        return new Out(c.z() - up, c.x() >> up, c.y() >> up, encoder.get().encode(tile, false).bytes());
      } catch (Exception e) {
        // Une tuile abîmée en silence se verrait trop tard : la construction s'arrête.
        throw new IllegalStateException("tuile " + group.getFirst().coord(), e);
      }
    }).toList();
    for (var t : done) {
      out.writeInt(t.z);
      out.writeInt(t.x);
      out.writeInt(t.y);
      out.writeInt(t.data.length);
      out.write(t.data);
    }
    return done.size();
  }

  static List<VectorTile.Feature> read(Tile tile) throws Exception {
    var out = new ArrayList<VectorTile.Feature>();
    for (var f : VectorTile.decode(Gzip.gunzip(tile.bytes()))) {
      var attrs = KEEP.get(f.layer());
      if (attrs == null) continue;
      var kept = new LinkedHashMap<>(f.tags());
      kept.keySet().retainAll(attrs);
      out.add(new VectorTile.Feature(f.layer(), VectorTile.NO_FEATURE_ID, f.geometry(), kept));
    }
    return out;
  }

  static List<VectorTile.Feature> join(List<Tile> group) throws Exception {
    var out = new ArrayList<VectorTile.Feature>();
    for (var t : group) {
      int dx = t.coord().x() & 1, dy = t.coord().y() & 1;
      // Le débord ne reste que sur les bords de la grande tuile.
      double b = 2 * BUFFER;
      var box = new Envelope(dx == 0 ? -b : 0, dx == 0 ? 256 : 256 + b, dy == 0 ? -b : 0, dy == 0 ? 256 : 256 + b);
      var place = AffineTransformation.translationInstance(256 * dx, 256 * dy).scale(.5, .5);
      for (var f : read(t)) {
        var parts = clip(f.geometry().decode(), box);
        if (parts.isEmpty()) continue;
        var ready = new ArrayList<Geometry>();
        for (var p : parts) {
          var g = place.transform(p);
          if (g instanceof Polygon) {
            var snapped = GeometryPrecisionReducer.reduce(g, GRID);
            for (int i = 0; i < snapped.getNumGeometries(); i++) {
              if (snapped.getGeometryN(i) instanceof Polygon q && !q.isEmpty()) ready.add(orient(q));
            }
          } else {
            ready.add(g);
          }
        }
        if (!ready.isEmpty()) {
          var g = VectorTile.encodeGeometry(GF.buildGeometry(ready));
          if (!g.isEmpty()) out.add(new VectorTile.Feature(f.layer(), VectorTile.NO_FEATURE_ID, g, f.tags()));
        }
      }
    }
    return out;
  }

  /** Découpe chaque morceau à part : des bâtiments mitoyens ne doivent pas se fondre. */
  static List<Geometry> clip(Geometry g, Envelope box) {
    var out = new ArrayList<Geometry>();
    var frame = GF.toGeometry(box);
    for (int i = 0; i < g.getNumGeometries(); i++) {
      var p = g.getGeometryN(i);
      if (!box.intersects(p.getEnvelopeInternal())) continue;
      int dim = p.getDimension();
      if (!box.contains(p.getEnvelopeInternal())) {
        // Point sur la limite entre deux tuiles : il est déjà dans la voisine.
        if (dim == 0) {
          var c = p.getCoordinate();
          if (c.x == 256 && box.getMaxX() == 256 || c.y == 256 && box.getMaxY() == 256) continue;
        }
        try {
          p = p.intersection(frame);
        } catch (RuntimeException e) {
          p = p.buffer(0).intersection(frame);
        }
      }
      for (int k = 0; k < p.getNumGeometries(); k++) {
        var q = p.getGeometryN(k);
        if (!q.isEmpty() && q.getDimension() == dim) out.add(q);
      }
    }
    return out;
  }

  /** Sens des contours : extérieur positif, trous négatifs. À l'envers, le polygone est perdu à la lecture. */
  static Polygon orient(Polygon p) {
    var shell = turn(p.getExteriorRing(), true);
    var holes = new LinearRing[p.getNumInteriorRing()];
    for (int i = 0; i < holes.length; i++) holes[i] = turn(p.getInteriorRingN(i), false);
    return GF.createPolygon(shell, holes);
  }

  static LinearRing turn(LinearRing r, boolean ccw) {
    return Orientation.isCCW(r.getCoordinateSequence()) == ccw ? r : (LinearRing) r.reverse();
  }

  /** Recolle ce que la limite entre les quatre tuiles a coupé. */
  static List<VectorTile.Feature> mend(String layer, List<VectorTile.Feature> features) throws Exception {
    return switch (layer) {
      case "water", "landcover", "landuse", "park" -> FeatureMerge.mergeOverlappingPolygons(features, 0);
      case "transportation", "transportation_name", "waterway", "boundary" -> {
        // Une rue à sens unique recollée pourrait changer de sens.
        var free = new ArrayList<VectorTile.Feature>();
        var rest = new ArrayList<VectorTile.Feature>();
        for (var f : features) (f.geometry().geomType() == GeometryType.LINE && !f.tags().containsKey("oneway") ? free : rest).add(f);
        rest.addAll(FeatureMerge.mergeLineStrings(free, 0, 0, BUFFER));
        yield rest;
      }
      case "building" -> blocks(features);
      default -> features;
    };
  }

  /** Bâtiments séparés de moins de deux fois cet écart réunis : passages de moins de 5 m. */
  static final double GAP = .2;
  /** Écart permis au contour des blocs : environ 5 m. */
  static final double SHAPE = .4;
  /** Cour comblée en dessous : environ 400 m². */
  static final double YARD = 2.5;
  /** Abri ou cabanon retiré en dessous : environ 30 m². */
  static final double SHED = .2;
  /** Angles vifs : un arrondi ajouterait des points. */
  static final BufferParameters SHARP = new BufferParameters(1, BufferParameters.CAP_SQUARE, BufferParameters.JOIN_MITRE, 2);

  /**
   * Bâtiments à plat, comme sur une carte routière : sans hauteur, réunis en blocs aux
   * contours simples. Les rues ne sont pas concernées.
   */
  static List<VectorTile.Feature> blocks(List<VectorTile.Feature> features) throws Exception {
    var wide = new ArrayList<Geometry>();
    for (var f : features) {
      var g = f.geometry().decode();
      for (int i = 0; i < g.getNumGeometries(); i++) {
        if (g.getGeometryN(i) instanceof Polygon p && !p.isEmpty()) wide.add(p);
      }
    }
    wide = touching(wide);
    wide.replaceAll(p -> BufferOp.bufferOp(p, GAP, SHARP));
    var ready = new ArrayList<Geometry>();
    for (var block : touching(wide)) {
      var back = BufferOp.bufferOp(block, -GAP, SHARP);
      for (int i = 0; i < back.getNumGeometries(); i++) {
        if (!(back.getGeometryN(i) instanceof Polygon p) || p.getArea() < SHED) continue;
        var yards = new ArrayList<LinearRing>();
        for (int k = 0; k < p.getNumInteriorRing(); k++) {
          if (Area.ofRing(p.getInteriorRingN(k).getCoordinateSequence()) >= YARD) yards.add(p.getInteriorRingN(k));
        }
        var plain = GF.createPolygon(p.getExteriorRing(), yards.toArray(LinearRing[]::new));
        var snapped = GeometryPrecisionReducer.reduce(TopologyPreservingSimplifier.simplify(plain, SHAPE), GRID);
        for (int k = 0; k < snapped.getNumGeometries(); k++) {
          if (snapped.getGeometryN(k) instanceof Polygon q && !q.isEmpty()) ready.add(orient(q));
        }
      }
    }
    if (ready.isEmpty()) return List.of();
    return List.of(new VectorTile.Feature("building", VectorTile.NO_FEATURE_ID, VectorTile.encodeGeometry(GF.buildGeometry(ready)), Map.of()));
  }

  /** Réunit les polygones voisins, groupe par groupe : bien plus rapide que toute la tuile d'un coup. */
  static ArrayList<Geometry> touching(List<Geometry> polygons) {
    var index = new STRtree();
    for (int i = 0; i < polygons.size(); i++) index.insert(polygons.get(i).getEnvelopeInternal(), i);
    var seen = new boolean[polygons.size()];
    var out = new ArrayList<Geometry>();
    for (int i = 0; i < seen.length; i++) {
      if (seen[i]) continue;
      seen[i] = true;
      var group = new ArrayList<Geometry>(List.of(polygons.get(i)));
      for (int k = 0; k < group.size(); k++) {
        for (Object n : index.query(group.get(k).getEnvelopeInternal())) {
          int j = (Integer) n;
          if (seen[j]) continue;
          seen[j] = true;
          group.add(polygons.get(j));
        }
      }
      var union = group.size() == 1 ? group.getFirst() : OverlayNGRobust.union(group);
      for (int k = 0; k < union.getNumGeometries(); k++) out.add(union.getGeometryN(k));
    }
    return out;
  }
}
