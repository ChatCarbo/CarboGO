//! Ville d'un arrêt : comment l'afficher devant son nom, et comment la chercher.

use crate::network::words;

/// Mots qui, seuls avec le nom de la ville, ne disent rien de plus : « Gare de Chartres ».
const GENERIC: [&str; 10] = [
    "gare", "sncf", "mairie", "eglise", "centre", "bourg", "de", "d", "du", "des",
];

/// Le nom commence-t-il par la ville (« Lille Flandres », « LILLE - République ») ?
pub fn starts_with_city(name: &str, city: &str) -> bool {
    let c = words(city);
    !c.is_empty() && words(name).starts_with(&c)
}

/// « Ville · Arrêt ». Le nom reste seul quand la ville y est déjà en évidence :
/// « Lille Flandres », « Versailles Rive Droite », « Mairie de Montreuil ». Les réseaux qui
/// l'écrivent à leur façon (« CUCQ - Trépied », « Bara A / SOISSONS ») sont ramenés à la
/// même forme.
pub fn label(name: &str, city: &str) -> String {
    let c = words(city);
    if c.is_empty() {
        return name.to_string();
    }
    let n = words(name);
    if n == c {
        // « VANY » : l'écriture de l'INSEE est plus lisible.
        return if shouted(name) { city } else { name }.to_string();
    }
    if n.starts_with(&c) {
        let (head, mut rest) = split_after(name, c.len());
        // Certains réseaux la répètent : « METZ - METZ Poincaré ».
        while words(rest).starts_with(&c) && shouted(split_after(rest, c.len()).0) {
            rest = split_after(rest, c.len()).1;
        }
        let rest = rest
            .trim_start_matches(|ch: char| !ch.is_alphanumeric())
            .trim_end_matches([' ', '-', '/']);
        // Seulement si la ville est criée en capitales par le réseau : « Persan - Beaumont »
        // et « Lille Flandres » sont de vrais noms de gares.
        return if shouted(head) && !rest.is_empty() {
            format!("{city} · {rest}")
        } else {
            name.to_string()
        };
    }
    if n.ends_with(&c) {
        for sep in [" / ", " - "] {
            if let Some((head, tail)) = name.rsplit_once(sep)
                && words(tail) == c
            {
                return format!("{city} · {}", head.trim());
            }
        }
        if n[..n.len() - c.len()]
            .iter()
            .all(|w| GENERIC.contains(&w.as_str()))
        {
            return name.to_string();
        }
    }
    format!("{city} · {name}")
}

/// Écrit tout en capitales ?
fn shouted(s: &str) -> bool {
    s.chars().filter(|c| c.is_alphabetic()).count() > 1 && !s.chars().any(char::is_lowercase)
}

/// Coupe après le `n`-ième mot.
fn split_after(s: &str, n: usize) -> (&str, &str) {
    let mut seen = 0;
    let mut inside = false;
    for (i, c) in s.char_indices() {
        if inside && !c.is_alphanumeric() {
            seen += 1;
            if seen == n {
                return s.split_at(i);
            }
        }
        inside = c.is_alphanumeric();
    }
    (s, "")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ville_devant_le_nom() {
        for (name, city, want) in [
            ("Châtelet", "Paris", "Paris · Châtelet"),
            ("Rue de Lille", "Paris", "Paris · Rue de Lille"),
            ("Rue de Lille", "Lille", "Lille · Rue de Lille"),
            ("Gare de Lyon", "Paris", "Paris · Gare de Lyon"),
            ("RÉPUBLIQUE", "Châteauroux", "Châteauroux · RÉPUBLIQUE"),
            // La ville y est déjà.
            ("Lille Flandres", "Lille", "Lille Flandres"),
            ("Paris Est", "Paris", "Paris Est"),
            ("Chartres", "Chartres", "Chartres"),
            ("Persan - Beaumont", "Persan", "Persan - Beaumont"),
            ("Mairie de Montreuil", "Montreuil", "Mairie de Montreuil"),
            ("Gare de Étain", "Étain", "Gare de Étain"),
            // Écritures propres à un réseau.
            ("CUCQ - Trépied - Abri", "Cucq", "Cucq · Trépied - Abri"),
            (
                "ST GERMAIN DE LIVET: mairie",
                "Saint-Germain-de-Livet",
                "Saint-Germain-de-Livet · mairie",
            ),
            ("METZ - METZ Poincaré", "Metz", "Metz · Poincaré"),
            ("LE THOLY - Rond point", "Le Tholy", "Le Tholy · Rond point"),
            ("Bara A / SOISSONS", "Soissons", "Soissons · Bara A"),
            ("VANY", "Vany", "Vany"),
            // « Lillers » n'est pas « Lille ».
            ("Lillers Centre", "Lille", "Lille · Lillers Centre"),
            // Hors de France, ou paquet plus ancien.
            ("Kehl", "", "Kehl"),
        ] {
            assert_eq!(label(name, city), want);
        }
    }
}
