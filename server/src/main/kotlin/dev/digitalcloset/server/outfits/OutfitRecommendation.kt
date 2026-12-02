package dev.digitalcloset.server.outfits

private const val CATEGORY_TOP = "top"
private const val CATEGORY_BOTTOM = "bottom"
private const val CATEGORY_ONE_PIECE = "one_piece"
private const val CATEGORY_SHOES = "shoes"
private const val CATEGORY_ACCESSORY = "accessory"
private const val CATEGORY_OUTERWEAR = "outerwear"
private const val COLOR_MATCH_POINTS = 2
private const val SHARED_TAG_POINTS = 3
private const val SAVED_ITEM_POINTS = 4
private const val WORN_ITEM_POINTS = 6
private const val LIKED_ITEM_POINTS = 4
private const val DISLIKED_ITEM_POINTS = -8
private const val LIKED_COMBINATION_ITEM_POINTS = 3
private const val WORN_COMBINATION_ITEM_POINTS = 5
private const val DISLIKED_COMBINATION_ITEM_POINTS = -4
private val optionalCategories = listOf(CATEGORY_SHOES, CATEGORY_ACCESSORY, CATEGORY_OUTERWEAR)
private val supportedCategories = setOf(
    CATEGORY_TOP,
    CATEGORY_BOTTOM,
    CATEGORY_ONE_PIECE,
    CATEGORY_SHOES,
    CATEGORY_ACCESSORY,
    CATEGORY_OUTERWEAR,
)

data class RecommendationGarment(
    val id: String,
    val category: String,
    val color: String,
    val tags: Set<String> = emptySet(),
    val occasions: Set<String> = emptySet(),
    val styles: Set<String> = emptySet(),
    val status: String = "active",
    val available: Boolean = true,
)

enum class FeedbackSignal {
    LIKE,
    DISLIKE,
    WORN,
    NEVER_SUGGEST_AGAIN,
}

sealed interface FeedbackTarget {
    data class Garment(val id: String) : FeedbackTarget
    data class Combination(val garmentIds: Set<String>) : FeedbackTarget
}

data class OutfitFeedback(val signal: FeedbackSignal, val target: FeedbackTarget)

data class OutfitRecommendationRequest(
    val garments: List<RecommendationGarment>,
    val occasion: String? = null,
    val style: String? = null,
    val feedback: List<OutfitFeedback> = emptyList(),
    val savedOutfits: List<Set<String>> = emptyList(),
    val wornOutfits: List<Set<String>> = emptyList(),
    /**
     * Garment IDs ordered from most recently worn to least recently worn.
     */
    val recentlyWornGarmentIds: List<String> = emptyList(),
    val limit: Int = 10,
)

data class RecommendedOutfit(
    val garments: List<RecommendationGarment>,
    val comboSignature: String,
    val score: Int,
    val explanation: String,
) {
    val garmentIds: Set<String>
        get() = garments.mapTo(sortedSetOf()) { it.id }
}

data class OutfitRecommendations(
    val outfits: List<RecommendedOutfit>,
    val missingItems: List<String>,
    val explanation: String?,
)

/**
 * Produces a stable batch of complete outfit candidates without reading or changing external state.
 */
fun recommendOutfits(request: OutfitRecommendationRequest): OutfitRecommendations {
    val activeGarments = request.garments
        .filter { it.status == "active" && it.available && it.category in supportedCategories }
        .distinctBy { it.id }
        .sortedBy { it.id }
    val eligibleGarments = activeGarments.filter { matchesFilters(it, request.occasion, request.style) }
    val completeCandidates = outfitCandidates(eligibleGarments)
        .distinctBy { canonicalComboSignature(it.map(RecommendationGarment::id).toSet()) }
    val neverSuggestAgain = request.feedback
        .asSequence()
        .filter { it.signal == FeedbackSignal.NEVER_SUGGEST_AGAIN }
        .mapNotNull { (it.target as? FeedbackTarget.Combination)?.garmentIds }
        .map(::canonicalComboSignature)
        .toSet()
    val candidates = completeCandidates.filterNot {
        canonicalComboSignature(it.map(RecommendationGarment::id).toSet()) in neverSuggestAgain
    }

    if (candidates.isEmpty()) {
        if (completeCandidates.isNotEmpty()) {
            return OutfitRecommendations(
                emptyList(),
                emptyList(),
                "All complete combinations are excluded by no-repeat feedback.",
            )
        }
        val missing = missingItems(activeGarments, eligibleGarments, request)
        return OutfitRecommendations(emptyList(), missing, fallbackExplanation(missing, request))
    }

    val recentlyWorn = request.recentlyWornGarmentIds.distinct()
    val recentPenaltyById = recentlyWorn
        .withIndex()
        .associate { (index, id) -> id to (recentlyWorn.size - index) }

    val recommendations = candidates
        .map { garments ->
            val ids = garments.mapTo(sortedSetOf()) { it.id }
            val signature = canonicalComboSignature(ids)
            RecommendedOutfit(
                garments = garments,
                comboSignature = signature,
                score = score(garments, request, recentPenaltyById),
                explanation = explain(garments, request),
            )
        }
        .sortedWith(compareByDescending<RecommendedOutfit> { it.score }.thenBy { it.comboSignature })
        .take(request.limit.coerceAtLeast(0))

    return OutfitRecommendations(recommendations, emptyList(), null)
}

/**
 * Makes a signature independent of the order in which outfit items were supplied.
 */
fun canonicalComboSignature(garmentIds: Set<String>): String = garmentIds.sorted().joinToString(",")

/**
 * Replaces one item if the candidate has the same outfit slot and remains active, available, and filter-compatible.
 */
fun replaceOutfitItem(
    outfit: List<RecommendationGarment>,
    garmentId: String,
    replacement: RecommendationGarment,
    occasion: String? = null,
    style: String? = null,
): List<RecommendationGarment>? {
    if (!hasValidOutfitStructure(outfit) || outfit.count { it.id == garmentId } != 1) return null
    val index = outfit.indexOfFirst { it.id == garmentId }
    val current = outfit[index]
    if (replacement.category != current.category ||
        replacement.status != "active" ||
        !replacement.available ||
        replacement.category !in supportedCategories ||
        !matchesFilters(replacement, occasion, style) ||
        outfit.withIndex().any { (itemIndex, item) -> itemIndex != index && item.id == replacement.id }
    ) return null

    return outfit.toMutableList().also { it[index] = replacement }
}

private fun outfitCandidates(garments: List<RecommendationGarment>): List<List<RecommendationGarment>> {
    val byCategory = garments.groupBy(RecommendationGarment::category)
    val bases = buildList {
        for (top in byCategory[CATEGORY_TOP].orEmpty()) {
            for (bottom in byCategory[CATEGORY_BOTTOM].orEmpty()) add(listOf(top, bottom))
        }
        byCategory[CATEGORY_ONE_PIECE].orEmpty().forEach { add(listOf(it)) }
    }
    val candidates = mutableListOf<List<RecommendationGarment>>()

    for (base in bases) {
        fun addOptionalItems(index: Int, current: List<RecommendationGarment>) {
            if (index == optionalCategories.size) {
                candidates += current
                return
            }

            addOptionalItems(index + 1, current)
            byCategory[optionalCategories[index]].orEmpty().forEach { optional ->
                addOptionalItems(index + 1, current + optional)
            }
        }
        addOptionalItems(0, base)
    }

    return candidates
}

private fun score(
    garments: List<RecommendationGarment>,
    request: OutfitRecommendationRequest,
    recentPenaltyById: Map<String, Int>,
): Int {
    var score = 0
    for (firstIndex in garments.indices) {
        for (secondIndex in firstIndex + 1 until garments.size) {
            val first = garments[firstIndex]
            val second = garments[secondIndex]
            if (first.color.equals(second.color, ignoreCase = true)) score += COLOR_MATCH_POINTS
            score += first.tags.count { tag ->
                second.tags.any { it.equals(tag, ignoreCase = true) }
            } * SHARED_TAG_POINTS
        }
    }

    val ids = garments.mapTo(hashSetOf()) { it.id }
    request.savedOutfits.forEach { score += it.count(ids::contains) * SAVED_ITEM_POINTS }
    request.wornOutfits.forEach { score += it.count(ids::contains) * WORN_ITEM_POINTS }
    request.feedback.forEach { feedback ->
        when (val target = feedback.target) {
            is FeedbackTarget.Garment -> if (target.id in ids) {
                score += when (feedback.signal) {
                    FeedbackSignal.LIKE -> LIKED_ITEM_POINTS
                    FeedbackSignal.WORN -> WORN_ITEM_POINTS
                    FeedbackSignal.DISLIKE -> DISLIKED_ITEM_POINTS
                    FeedbackSignal.NEVER_SUGGEST_AGAIN -> 0
                }
            }
            is FeedbackTarget.Combination -> {
                val overlap = target.garmentIds.count(ids::contains)
                score += when (feedback.signal) {
                    FeedbackSignal.LIKE -> overlap * LIKED_COMBINATION_ITEM_POINTS
                    FeedbackSignal.WORN -> overlap * WORN_COMBINATION_ITEM_POINTS
                    FeedbackSignal.DISLIKE -> overlap * DISLIKED_COMBINATION_ITEM_POINTS
                    FeedbackSignal.NEVER_SUGGEST_AGAIN -> 0
                }
            }
        }
    }
    score -= garments.sumOf { recentPenaltyById[it.id] ?: 0 }
    return score
}

private fun explain(
    garments: List<RecommendationGarment>,
    request: OutfitRecommendationRequest,
): String {
    val ids = garments.mapTo(hashSetOf()) { it.id }
    if (request.savedOutfits.any { it == ids }) return "Similar to an outfit you saved."
    if (request.wornOutfits.any { it == ids }) return "Similar to an outfit you wore."
    if (request.savedOutfits.any { saved -> saved.any(ids::contains) }) {
        return "Includes pieces from an outfit you saved."
    }
    if (request.wornOutfits.any { worn -> worn.any(ids::contains) }) {
        return "Includes pieces from an outfit you wore."
    }
    if (request.feedback.any { feedback ->
            feedback.signal == FeedbackSignal.LIKE &&
                feedback.target is FeedbackTarget.Combination &&
                feedback.target.garmentIds.any(ids::contains)
        }
    ) return "Includes pieces from an outfit you liked."
    if (request.feedback.any { feedback ->
            feedback.signal == FeedbackSignal.WORN &&
                feedback.target is FeedbackTarget.Combination &&
                feedback.target.garmentIds.any(ids::contains)
        }
    ) return "Includes pieces from an outfit you wore."
    if (request.occasion != null &&
        garments.all { it.occasions.isNotEmpty() && it.occasions.matches(request.occasion) }
    ) {
        return "Matches the selected occasion."
    }
    if (request.style != null &&
        garments.all { it.styles.isNotEmpty() && it.styles.matches(request.style) }
    ) {
        return "Matches the selected style."
    }
    if (garments.any { garment -> request.recentlyWornGarmentIds.none { it == garment.id } } &&
        request.recentlyWornGarmentIds.isNotEmpty()
    ) return "Includes pieces you have not worn recently."
    if (garments.any { first ->
            garments.any { second ->
                first !== second && first.tags.any { tag -> second.tags.any { it.equals(tag, ignoreCase = true) } }
            }
        }
    ) {
        return "Shares a style tag across its pieces."
    }
    if (garments.any { first ->
            garments.any { second -> first !== second && first.color.equals(second.color, ignoreCase = true) }
        }
    ) return "Repeats a color across its pieces."
    return "A complete outfit from available closet pieces."
}

private fun missingItems(
    activeGarments: List<RecommendationGarment>,
    eligibleGarments: List<RecommendationGarment>,
    request: OutfitRecommendationRequest,
): List<String> {
    if (hasCoreOutfit(activeGarments) && !hasCoreOutfit(eligibleGarments)) {
        val missingFilters = buildList {
            if (request.occasion != null &&
                !hasCoreOutfit(activeGarments.filter { matchesFilters(it, request.occasion, null) })
            ) add("occasion: ${request.occasion}")
            if (request.style != null &&
                !hasCoreOutfit(activeGarments.filter { matchesFilters(it, null, request.style) })
            ) add("style: ${request.style}")
        }
        return missingFilters.ifEmpty { listOf("items matching the selected occasion and style") }
    }

    val categories = eligibleGarments.mapTo(hashSetOf()) { it.category }
    if (CATEGORY_ONE_PIECE in categories) return emptyList()
    return when {
        CATEGORY_TOP !in categories && CATEGORY_BOTTOM !in categories -> listOf("top + bottom", CATEGORY_ONE_PIECE)
        CATEGORY_TOP !in categories -> listOf(CATEGORY_TOP)
        CATEGORY_BOTTOM !in categories -> listOf(CATEGORY_BOTTOM)
        else -> listOf("items matching the selected occasion or style")
    }
}

private fun hasCoreOutfit(garments: List<RecommendationGarment>): Boolean {
    val categories = garments.mapTo(hashSetOf()) { it.category }
    return CATEGORY_ONE_PIECE in categories ||
        (CATEGORY_TOP in categories && CATEGORY_BOTTOM in categories)
}

private fun fallbackExplanation(missing: List<String>, request: OutfitRecommendationRequest): String =
    when {
        missing == listOf("top + bottom", CATEGORY_ONE_PIECE) ->
            "Add a top and bottom, or a one-piece garment, to make a complete outfit."
        missing.any { it.startsWith("occasion:") || it.startsWith("style:") } ->
            "Add garments matching the selected occasion or style, then try again."
        request.occasion != null || request.style != null ->
            "No complete outfit matches the selected filters. Add or update closet items and try again."
        else -> "Add the missing closet items to make a complete outfit."
    }

private fun hasValidOutfitStructure(outfit: List<RecommendationGarment>): Boolean {
    if (outfit.map(RecommendationGarment::id).distinct().size != outfit.size) return false
    if (outfit.any { it.category !in supportedCategories }) return false
    if (optionalCategories.any { category -> outfit.count { it.category == category } > 1 }) return false

    val hasTopAndBottom = outfit.any { it.category == CATEGORY_TOP } &&
        outfit.any { it.category == CATEGORY_BOTTOM }
    val hasOnePiece = outfit.any { it.category == CATEGORY_ONE_PIECE }
    return hasTopAndBottom.xor(hasOnePiece) &&
        outfit.count { it.category == CATEGORY_TOP } <= 1 &&
        outfit.count { it.category == CATEGORY_BOTTOM } <= 1 &&
        outfit.count { it.category == CATEGORY_ONE_PIECE } <= 1
}

private fun matchesFilters(garment: RecommendationGarment, occasion: String?, style: String?): Boolean =
    (occasion == null || garment.occasions.matches(occasion)) &&
        (style == null || garment.styles.matches(style))

private fun Set<String>.matches(requested: String): Boolean =
    isEmpty() || any { it.equals(requested, ignoreCase = true) }
