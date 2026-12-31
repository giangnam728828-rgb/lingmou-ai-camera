package com.lingmou.aicamera.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneLabelMapperTest {
    @Test
    fun rawLabelsMapToAllUserFacingSceneCategories() {
        val cases = mapOf(
            "Person" to SceneCategory.PORTRAIT,
            "Landscape" to SceneCategory.LANDSCAPE,
            "Food" to SceneCategory.FOOD,
            "Dog" to SceneCategory.PET,
            "Skyscraper" to SceneCategory.BUILDING_CITY,
            "Flower" to SceneCategory.PLANT,
            "Room" to SceneCategory.INDOOR,
            "Mountain" to SceneCategory.SKY_COAST_MOUNTAIN,
            "Night" to SceneCategory.NIGHT_LOW_LIGHT,
        )
        for ((label, expected) in cases) {
            assertEquals(label, expected, SceneLabelMapper.categoryFor(label))
        }
    }

    @Test
    fun mapperHandlesCasePunctuationPhrasesAndUnknownLabels() {
        assertEquals(SceneCategory.NIGHT_LOW_LIGHT, SceneLabelMapper.categoryFor("  Street-Light "))
        assertEquals(SceneCategory.INDOOR, SceneLabelMapper.categoryFor("living room"))
        assertEquals(SceneCategory.SKY_COAST_MOUNTAIN, SceneLabelMapper.categoryFor("Blue Sky"))
        assertNull(SceneLabelMapper.categoryFor(""))
        assertNull(SceneLabelMapper.categoryFor("   "))
        assertNull(SceneLabelMapper.categoryFor("abstract pattern"))
    }

    @Test
    fun aggregationWeightsLabelsAndNeverEmitsRawTextAsCategory() {
        val scores = SceneLabelMapper.map(
            listOf(
                RawLabel("Dog", 0.8f),
                RawLabel("Cat", 0.7f),
                RawLabel("Person", 0.4f),
                RawLabel("abstract", 0.99f),
            ),
        )
        assertEquals(SceneCategory.PET, scores.first().category)
        assertTrue(scores.first().score > 0.8f && scores.first().score <= 1f)
        assertEquals(listOf("Dog", "Cat"), scores.first().matchedLabels)
        assertTrue(scores.any { it.category == SceneCategory.PORTRAIT })
        assertTrue(scores.none { it.category == SceneCategory.OTHER })
    }
}
