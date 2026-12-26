package dev.freefall.android.creator

data class RubricItem(
    val id: String,
    val title: String,
    val points: Int,
    val fullMarks: String,
    val commonFail: String,
)

data class RubricSection(
    val id: String,
    val title: String,
    val maxPoints: Int,
    val items: List<RubricItem>,
)

/**
 * Interactive 100-point Instagram profile audit backed by `rubric.json`.
 */
class ProfileRubric(
    val version: String,
    val totalPoints: Int,
    val note: String,
    val items: List<RubricItem>,
    val sections: List<RubricSection>,
) {
    fun scoreFor(checkedIds: Set<String>): Int =
        items.filter { it.id in checkedIds }.sumOf { it.points }

    fun gradeFor(score: Int): String = when {
        score >= 85 -> "Strong"
        score >= 65 -> "Solid"
        score >= 45 -> "Needs work"
        else -> "First pass"
    }

    companion object {
        private val SECTION_DEFS = listOf(
            Triple("identity", "Search & First Impression", setOf("name_field", "bio_first_line", "bio_body", "handle", "photo")),
            Triple("conversion", "Grid & Conversion", setOf("pinned_three", "link", "highlights", "grid_legibility")),
            Triple("signals", "Activity & Trust", setOf("category_contact", "recent_activity", "story_presence")),
        )

        private val TITLES = mapOf(
            "name_field" to "Name Field (30 chars)",
            "bio_first_line" to "Bio First Line",
            "bio_body" to "Bio Proof / Offer",
            "pinned_three" to "Pinned Three Posts",
            "link" to "Single Destination Link",
            "highlights" to "Buyer-Focused Highlights",
            "grid_legibility" to "First 9 Grid Covers",
            "photo" to "Profile Photo",
            "handle" to "Readable Handle",
            "category_contact" to "Category & Contact Buttons",
            "recent_activity" to "Recent Activity & Replies",
            "story_presence" to "Story Presence",
        )

        fun fromJson(rubricJson: String): ProfileRubric {
            val raw = CreatorJson.decodeFromString(RawRubricFile.serializer(), rubricJson)
            val items = raw.items.map { item ->
                RubricItem(
                    id = item.id,
                    title = TITLES[item.id] ?: item.id.replace('_', ' ').replaceFirstChar { it.uppercase() },
                    points = item.points,
                    fullMarks = item.fullMarks,
                    commonFail = item.commonFail,
                )
            }
            val assignedIds = mutableSetOf<String>()
            val sections = SECTION_DEFS.mapNotNull { (secId, secTitle, ids) ->
                val secItems = items.filter { it.id in ids }
                if (secItems.isEmpty()) return@mapNotNull null
                assignedIds.addAll(secItems.map { it.id })
                RubricSection(
                    id = secId,
                    title = secTitle,
                    maxPoints = secItems.sumOf { it.points },
                    items = secItems,
                )
            }.toMutableList()

            val leftover = items.filterNot { it.id in assignedIds }
            if (leftover.isNotEmpty()) {
                sections.add(
                    RubricSection(
                        id = "other",
                        title = "Other Checks",
                        maxPoints = leftover.sumOf { it.points },
                        items = leftover,
                    ),
                )
            }

            return ProfileRubric(
                version = raw.version,
                totalPoints = raw.total,
                note = raw.note,
                items = items,
                sections = sections,
            )
        }
    }
}
