package io.github.chatcarbo.carbogo

import android.content.Context
import org.json.JSONArray

/** Une région entière à garder sur le téléphone : ses carrés de carte, et les paquets de ses horaires. */
class MapRegion(
    val id: String,
    val name: String,
    /** Paquets horaires ajoutés avec la carte. */
    val packs: Set<String>,
    /** À télécharger pour la carte, en Mo ; [measured] : mesuré sur la carte publiée, sinon estimé. */
    val megabytes: Int,
    val measured: Boolean,
    streets: Set<MapCell>,
) {
    /** Environs d'abord, puis les rues : la région s'affiche avant la fin du téléchargement. */
    val cells: Set<MapCell> = streets.mapTo(LinkedHashSet()) { it.parent(MapCell.AREA) } + streets

    val sizeLabel: String get() = (if (measured) "" else "≈ ") + tr("$megabytes Mo", "$megabytes MB")

    companion object {
        /** Toutes les régions, par ordre alphabétique (assets/regions-carte.json, .github/scripts/regions-carte.py). */
        fun load(context: Context): List<MapRegion> {
            val a = JSONArray(context.assets.open("regions-carte.json").bufferedReader().use { it.readText() })
            return (0 until a.length()).map(a::getJSONObject).map { o ->
                val streets = LinkedHashSet<MapCell>()
                val rows = o.getJSONArray("rangees")
                for (i in 0 until rows.length()) {
                    val row = rows.getJSONArray(i)
                    for (k in 1 until row.length() step 2) {
                        for (x in row.getInt(k)..row.getInt(k + 1)) streets += MapCell(MapCell.STREETS, x, row.getInt(0))
                    }
                }
                val packs = o.getJSONArray("paquets").let { p -> (0 until p.length()).map(p::getString).toSet() }
                MapRegion(o.getString("id"), o.getString("nom"), packs, o.getInt("mo"), o.getBoolean("mesure"), streets)
            }
        }
    }
}

/** Où en est la carte d'une région choisie. */
data class RegionCover(
    /** Part de ses carrés que la carte publiée contient (0 à 1). */
    val published: Double,
    /** Part de ceux-là déjà sur le téléphone (0 à 1). */
    val held: Double,
) {
    /** Les carrés de frontière peuvent être publiés avec la région voisine : ils ne font pas une carte. */
    val available: Boolean get() = published > 0.5
    val complete: Boolean get() = available && held >= 1.0
}
