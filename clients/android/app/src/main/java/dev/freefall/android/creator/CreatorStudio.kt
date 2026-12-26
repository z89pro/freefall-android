package dev.freefall.android.creator

import android.content.Context

/**
 * Convenience container bundling all offline Creator Studio tools and the 116-style catalog.
 */
class CreatorStudio(
    val hookScorer: HookScorer,
    val humanizer: TextHumanizer,
    val swipeRanker: SwipeRanker,
    val profileRubric: ProfileRubric,
    val styleCatalog: StyleCatalog,
) {
    val beatTimer: BeatTimer = BeatTimer
    val captionLinter: CaptionLinter = CaptionLinter

    companion object {
        fun fromJsonStrings(
            stylesIndexJson: String,
            animationStylesJson: String,
            slopJson: String,
            hooksJson: String,
            rubricJson: String,
        ): CreatorStudio {
            val hookScorer = HookScorer.fromJson(hooksJson)
            return CreatorStudio(
                hookScorer = hookScorer,
                humanizer = TextHumanizer.fromJson(slopJson),
                swipeRanker = SwipeRanker(hookScorer),
                profileRubric = ProfileRubric.fromJson(rubricJson),
                styleCatalog = StyleCatalog.fromJson(stylesIndexJson, animationStylesJson),
            )
        }

        fun fromAssets(context: Context): CreatorStudio = fromJsonStrings(
            stylesIndexJson = CreatorAssets.readAssetText(context, CreatorAssets.STYLES_INDEX),
            animationStylesJson = CreatorAssets.readAssetText(context, CreatorAssets.ANIMATION_STYLES),
            slopJson = CreatorAssets.readAssetText(context, CreatorAssets.SLOP),
            hooksJson = CreatorAssets.readAssetText(context, CreatorAssets.HOOKS),
            rubricJson = CreatorAssets.readAssetText(context, CreatorAssets.RUBRIC),
        )
    }
}
