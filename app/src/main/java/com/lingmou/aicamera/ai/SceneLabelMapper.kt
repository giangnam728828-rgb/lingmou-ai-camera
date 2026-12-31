package com.lingmou.aicamera.ai


/**
 * Maps ML Kit image-labeling text labels into the small set of user-facing scene categories.
 * Raw model labels are intentionally never passed to the UI.
 */
object SceneLabelMapper {
    private val keywords: Map<SceneCategory, Set<String>> = mapOf(
        SceneCategory.PORTRAIT to setOf(
            "person", "people", "portrait", "human", "face", "selfie", "man", "woman",
            "child", "boy", "girl", "smile", "family", "couple",
        ),
        SceneCategory.LANDSCAPE to setOf(
            "landscape", "scenery", "nature", "outdoor", "countryside", "field", "meadow",
            "valley", "wilderness", "park", "forest", "woodland", "trail",
        ),
        SceneCategory.FOOD to setOf(
            "food", "dish", "meal", "cuisine", "fruit", "vegetable", "dessert", "cake",
            "bread", "meat", "pizza", "pasta", "noodle", "rice", "salad", "soup", "drink",
            "beverage", "coffee", "tea", "snack", "breakfast", "lunch", "dinner", "produce",
        ),
        SceneCategory.PET to setOf(
            "pet", "dog", "cat", "puppy", "kitten", "animal", "bird", "fish", "rabbit",
            "hamster", "horse", "wildlife",
        ),
        SceneCategory.BUILDING_CITY to setOf(
            "building", "architecture", "city", "urban", "skyscraper", "house", "street",
            "bridge", "tower", "facade", "construction", "downtown", "skyline", "road",
        ),
        SceneCategory.PLANT to setOf(
            "plant", "flower", "tree", "leaf", "grass", "garden", "houseplant", "foliage",
            "blossom", "rose", "bouquet", "succulent", "branch",
        ),
        SceneCategory.INDOOR to setOf(
            "room", "interior", "indoor", "furniture", "table", "chair", "bed", "kitchen",
            "office", "living", "window", "lamp", "ceiling", "floor", "wall", "desk",
            "shelf", "sofa", "couch",
        ),
        SceneCategory.SKY_COAST_MOUNTAIN to setOf(
            "sky", "cloud", "sunset", "sunrise", "beach", "coast", "ocean", "sea", "lake",
            "mountain", "hill", "water", "horizon", "snow", "island", "wave",
        ),
        SceneCategory.NIGHT_LOW_LIGHT to setOf(
            "night", "evening", "dark", "dusk", "midnight", "nightlife", "fireworks",
            "moon", "star", "candle", "neon",
        ),
    )

    private val phraseRules: List<Pair<String, SceneCategory>> = listOf(
        "street light" to SceneCategory.NIGHT_LOW_LIGHT,
        "living room" to SceneCategory.INDOOR,
        "night sky" to SceneCategory.NIGHT_LOW_LIGHT,
        "blue sky" to SceneCategory.SKY_COAST_MOUNTAIN,
        "fast food" to SceneCategory.FOOD,
        "sea food" to SceneCategory.FOOD,
    )

    fun categoryFor(rawLabel: String): SceneCategory? {
        val normalized = normalize(rawLabel)
        if (normalized.isEmpty()) return null
        phraseRules.firstOrNull { (phrase, _) -> normalized.contains(phrase) }?.let { return it.second }
        val tokens = normalized.split(' ').filter { it.isNotEmpty() }
        for ((category, words) in keywords) {
            if (tokens.any { it in words }) return category
        }
        return null
    }

    private fun normalize(raw: String): String =
        raw.lowercase().map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("")
            .replace(Regex("\\s+"), " ").trim()

    /**
     * Aggregates raw labels into scores per scene category: the strongest label dominates and
     * additional matching labels add a small bonus (bounded, so distinct categories keep margins).
     */
    fun map(labels: List<RawLabel>): List<SceneScore> {
        val weightsByCategory = linkedMapOf<SceneCategory, MutableList<Pair<String, Float>>>()
        for (raw in labels) {
            if (!raw.confidence.isFinite() || raw.confidence <= 0f) continue
            val category = categoryFor(raw.text) ?: continue
            weightsByCategory.getOrPut(category) { mutableListOf() }
                .add(raw.text to raw.confidence.coerceIn(0f, 1f))
        }
        return weightsByCategory.map { (category, entries) ->
            val maxWeight = entries.maxOf { it.second }
            val rest = entries.sumOf { it.second.toDouble() }.toFloat() - maxWeight
            val score = (maxWeight + rest * 0.15f).coerceIn(0f, 1f)
            SceneScore(category, score, entries.map { it.first }.distinct())
        }.sortedByDescending { it.score }
    }

    /** Test/diagnostic helper exposing the supported keyword set without leaking raw labels to UI. */
    fun supportedKeywords(): Map<SceneCategory, Set<String>> = keywords
}
