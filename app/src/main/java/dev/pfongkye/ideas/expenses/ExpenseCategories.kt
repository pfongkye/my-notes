package dev.pfongkye.ideas.expenses

/** A category made on first use. [name] is a stable key the screens translate. */
data class DefaultCategory(val name: String, val iconKey: String, val color: Int, val keywords: List<String>)

/** The categories every user starts with, and the words (English and French) that point to each. Pure JVM. */
object ExpenseCategories {
    val defaults: List<DefaultCategory> = listOf(
        DefaultCategory(
            "Food", "restaurant", 0xFFE57373.toInt(),
            listOf(
                "lunch", "dinner", "breakfast", "restaurant", "coffee", "cafe", "pizza", "burger", "sandwich", "snack", "takeaway",
                "déjeuner", "dejeuner", "dîner", "diner", "petit-déjeuner", "café", "resto", "boulangerie", "kebab", "sushi", "repas",
            ),
        ),
        DefaultCategory(
            "Groceries", "cart", 0xFF81C784.toInt(),
            listOf(
                "bread", "milk", "eggs", "cheese", "fruit", "fruits", "vegetables", "meat", "rice", "pasta", "supermarket", "groceries",
                "lidl", "aldi", "carrefour", "auchan", "leclerc", "intermarché", "monoprix", "pain", "lait", "oeufs", "œufs", "fromage",
                "légumes", "legumes", "viande", "riz", "pâtes", "pates", "courses", "supermarché",
            ),
        ),
        DefaultCategory("Water", "water", 0xFF4FC3F7.toInt(), listOf("water", "eau", "evian", "volvic", "perrier")),
        DefaultCategory(
            "Transport", "car", 0xFFFFB74D.toInt(),
            listOf(
                "taxi", "bus", "train", "metro", "métro", "tram", "fuel", "gas", "petrol", "essence", "diesel", "uber", "parking", "navigo",
                "ticket", "toll", "péage", "peage", "sncf", "flight", "vol",
            ),
        ),
        DefaultCategory(
            "Housing", "home", 0xFF9575CD.toInt(),
            listOf("rent", "loyer", "electricity", "électricité", "electricite", "internet", "heating", "chauffage", "insurance", "assurance", "edf"),
        ),
        DefaultCategory(
            "Health", "health", 0xFFF06292.toInt(),
            listOf("pharmacy", "pharmacie", "doctor", "médecin", "medecin", "medicine", "médicament", "dentist", "dentiste", "optician", "opticien"),
        ),
        DefaultCategory(
            "Leisure", "leisure", 0xFF4DB6AC.toInt(),
            listOf("cinema", "cinéma", "netflix", "spotify", "game", "jeu", "concert", "museum", "musée", "theatre", "théâtre", "bar", "drinks", "gym", "sport"),
        ),
        DefaultCategory("Other", "other", 0xFF90A4AE.toInt(), emptyList()),
    )

    /** The default category a [word] points to, or null. */
    fun keyFor(word: String): String? = defaults.firstOrNull { word in it.keywords }?.name
}
