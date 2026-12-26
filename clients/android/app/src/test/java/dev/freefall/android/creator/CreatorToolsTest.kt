package dev.freefall.android.creator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class CreatorToolsTest {
    private lateinit var studio: CreatorStudio

    private fun readAsset(name: String): String {
        val candidates = listOf(
            File("src/main/assets/creator/$name"),
            File("app/src/main/assets/creator/$name"),
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("Could not find creator asset $name from cwd=${File(".").absolutePath}")
        return file.readText(Charsets.UTF_8)
    }

    @Before
    fun setUp() {
        studio = CreatorStudio.fromJsonStrings(
            stylesIndexJson = readAsset("styles_index.json"),
            animationStylesJson = readAsset("animation_styles.json"),
            slopJson = readAsset("slop.json"),
            hooksJson = readAsset("hooks.json"),
            rubricJson = readAsset("rubric.json"),
        )
    }

    @Test
    fun styleCatalogLoads116StylesAndFiltersCleanly() {
        val catalog = studio.styleCatalog
        assertEquals(116, catalog.totalCount)
        assertEquals(100, catalog.filmCount)
        assertEquals(16, catalog.animationCount)

        assertTrue(catalog.categories().isNotEmpty())
        assertTrue(catalog.categories(StyleSuite.ANIMATION).isNotEmpty())

        val blueprint = catalog.bySlug("blueprint")
        assertNotNull(blueprint)
        assertEquals(StyleSuite.FILM, blueprint!!.suite)

        val vox = catalog.bySlug("vox")
        assertNotNull(vox)
        assertEquals(StyleSuite.ANIMATION, vox!!.suite)

        val hits = catalog.filter(query = "voxel", suite = StyleSuite.ANIMATION)
        assertTrue(hits.any { it.slug == "minecraft" })

        val prompt = catalog.buildPrompt(blueprint, "How GPS clocks stay synced")
        assertTrue(prompt.contains("Blueprint"))
        assertTrue(prompt.contains("How GPS clocks stay synced"))
        assertTrue(prompt.contains("Freefall brain"))
    }

    @Test
    fun hookScorerScoresStrongAndWeakHooksAndMatchesFormulas() {
        assertEquals(26, studio.hookScorer.allFormulas().size)

        val strong = studio.hookScorer.score("\$18,000 is what one missing clause cost me.")
        assertEquals(HookVerdict.STRONG, strong.verdict)
        assertTrue("Expected score >= 70, got ${strong.score}", strong.score >= 70.0)
        assertTrue(strong.matchedFormulas.any { it.name == "Cost Confession" })
        assertTrue(strong.dealbreakers.isEmpty())

        val weak = studio.hookScorer.score("Hey guys stop scrolling in this video I will share #tips 🚀")
        assertEquals(HookVerdict.WEAK, weak.verdict)
        assertTrue(weak.dealbreakers.size >= 3)

        val ranked = studio.hookScorer.rank(listOf(weak.hook, strong.hook))
        assertEquals(strong.hook, ranked.first().hook)
    }

    @Test
    fun beatTimerCalculatesDurationMarkersLoopAndTargetDelta() {
        val script = """
            $18,000 is what one bad clause cost me.
            I forgot to define scope in the contract.
            So the client asked for six extra revisions.
            Define scope before you sign, and save that $18,000.
        """.trimIndent()
        val report = studio.beatTimer.analyze(script, wpm = 165.0, targetSeconds = 15.0)
        assertTrue(report.totalWords > 20)
        assertTrue(report.totalSeconds > 5.0)
        assertNotNull(report.targetDeltaSeconds)
        assertEquals("HOOK", report.beats.first().label)
        assertEquals("CTA", report.beats.last().label)
        assertTrue(report.notes.any { it.contains("Loops") })
    }

    @Test
    fun captionLinterEnforcesTruncationCapCtaAndKeywords() {
        val good = buildString {
            appendLine("One clause saved me \$4,200 on my last design project in March.")
            appendLine()
            appendLine("I stopped writing vague timelines and added a revision cap before sending the PDF.")
            appendLine("Save this before your next client call.")
            appendLine()
            append("#freelancing #proposals #designbusiness")
        }
        val goodReport = studio.captionLinter.lint(good, keywords = listOf("clause", "proposals"))
        assertEquals(CaptionVerdict.READY, goodReport.verdict)
        assertTrue(goodReport.truncated)
        assertEquals(125, goodReport.visiblePreview.length)
        assertEquals(3, goodReport.hashtags.size)
        assertTrue(goodReport.issues.isEmpty())

        val bad = "#viral #fyp #explore #reels #trending #instagood https://example.com/bio"
        val badReport = studio.captionLinter.lint(bad, keywords = listOf("missingterm"))
        assertEquals(CaptionVerdict.FIX, badReport.verdict)
        assertTrue(badReport.hashtags.size > CaptionLinter.HASHTAG_CAP)
        assertEquals(1, badReport.links.size)
        assertTrue(badReport.issues.isNotEmpty())
    }

    @Test
    fun textHumanizerStripsInvisibleCharsTypographyAndSlop() {
        val dirty = "In today\u2019s fast-paced world\u200B, we must delve into\u00A0transformative AI\u2014it\u2019s not just a tool, it\u2019s a game changer! Check https://example.com/ai-guide"
        val res = studio.humanizer.humanize(dirty)

        assertFalse(res.cleanedText.contains('\u200B'))
        assertFalse(res.cleanedText.contains('\u00A0'))
        assertFalse(res.cleanedText.contains('—'))
        assertFalse(res.cleanedText.contains('’'))
        assertFalse(res.cleanedText.lowercase().contains("delve into"))
        assertTrue(res.cleanedText.contains("https://example.com/ai-guide"))
        assertTrue(res.artifactsRemoved >= 4)
        assertTrue(res.structuralFlags.any { it.find.contains("not just", ignoreCase = true) })
        assertTrue(res.reportBefore.matchedTerms.isNotEmpty())
    }

    @Test
    fun swipeRankerHandlesSimpleTsvAndPlainLines() {
        val tsv = """
            Viral Reel A	120000	10000
            Steady Reel B	15000	10000
            Breakout Reel C	250000	12000
        """.trimIndent()
        val report = studio.swipeRanker.rank(tsv)
        assertEquals(3, report.totalItems)
        assertEquals("Breakout Reel C", report.rows.first().label)
        assertTrue(report.rows.first().outlierMultiple!! > 20.0)
        assertEquals(1, report.rows.first().rank)

        val plain = studio.swipeRanker.rank("Stop posting daily.\n\$18,000 is what one mistake cost me.")
        assertEquals(2, plain.totalItems)
        assertTrue(plain.rows.any { it.formulaName == "Cost Confession" })
    }

    @Test
    fun profileRubricLoads12ItemsSummingTo100() {
        val rubric = studio.profileRubric
        assertEquals(100, rubric.totalPoints)
        assertEquals(12, rubric.items.size)
        assertEquals(100, rubric.items.sumOf { it.points })
        assertTrue(rubric.sections.size >= 3)

        assertEquals(0, rubric.scoreFor(emptySet()))
        assertEquals("First pass", rubric.gradeFor(0))
        val allIds = rubric.items.map { it.id }.toSet()
        assertEquals(100, rubric.scoreFor(allIds))
        assertEquals("Strong", rubric.gradeFor(100))
    }
}
