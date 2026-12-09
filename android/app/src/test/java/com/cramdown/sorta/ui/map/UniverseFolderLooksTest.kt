package com.cramdown.sorta.ui.map

import com.cramdown.sorta.ideas.GraphStyleChoice
import com.cramdown.sorta.ideas.SampleIdeas
import com.cramdown.sorta.map.SpaceBodies
import com.cramdown.sorta.map.SpaceStyle
import com.cramdown.sorta.map.UniverseBeams
import com.cramdown.sorta.map.UniverseLooks
import com.cramdown.sorta.map.UniversePlan
import com.cramdown.sorta.map.UniverseRole
import com.cramdown.sorta.ui.ideas.MapLinkLength
import com.cramdown.sorta.ui.ideas.universeInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Folder looks under the Universe (iOS's dress, GraphUniverseScene.swift:89-92, :285-296): a galaxy's
 * look re-skins its planets, moons and pulsar, each keeping its role, orbit and size; its folders and
 * comets, and every other galaxy, are drawn as before. Before this, Android's Universe left them out.
 */
class UniverseFolderLooksTest {
    private val book = SampleIdeas.book()
    private val plan = UniversePlan.of(universeInput(book, book.allEdges(), MapLinkLength.STANDARD))

    private fun codes(scene: MapScene): Map<Int, Int> {
        val tree = scene.tree
        return (0 until tree.nodeCount).associate { k -> tree.order[k] to tree.groups[k].toInt() }
    }

    @Test fun aGalaxysLookReskinsItsPlanetsMoonsAndPulsarOnly() {
        val b = plan.bodies
        val restylable = setOf(UniverseRole.GAS_GIANT, UniverseRole.ROCKY, UniverseRole.MOON, UniverseRole.PULSAR)
        // the galaxy with the most bodies a look can take
        val galaxy = b.indices.filter { b[it].role == UniverseRole.GALAXY }
            .maxByOrNull { g -> b.count { it.galaxy == g && it.role in restylable } }
        assertTrue("the sample ideas plan a galaxy", galaxy != null)
        val folder = book.folders.first { it.id.equals(b[galaxy!!].id, ignoreCase = true) }
        val looks = GraphStyleChoice.folders(GraphStyleChoice.encode(mapOf(folder.id to SpaceStyle.SUN)))
        val plain = codes(MapScene.universe(plan))
        val styled = codes(MapScene.universe(plan, looks = looks))
        var restyled = 0
        for (i in b.indices) {
            assertEquals("no look: as its role", UniverseBeams.style(b[i].role).code, plain[i])
            val takes = b[i].galaxy == galaxy && b[i].role in restylable
            if (takes) restyled++
            assertEquals("${b[i].role} in galaxy ${b[i].galaxy}", if (takes) SpaceStyle.SUN.code else plain[i], styled[i])
        }
        assertTrue("some bodies took the look", restyled > 0)
    }

    @Test fun aRestyledBodyKeepsItsSize() {
        val planet = plan.bodies.first { it.role == UniverseRole.ROCKY || it.role == UniverseRole.GAS_GIANT }
        assertNull("its own style is no restyle", UniverseBeams.restyled(planet.role, UniverseBeams.style(planet.role)))
        assertNull("a comet never takes one", UniverseBeams.restyled(UniverseRole.COMET, SpaceStyle.SUN))
        assertNull("nor a galaxy", UniverseBeams.restyled(UniverseRole.GALAXY, SpaceStyle.SUN))
        for (look in listOf(SpaceStyle.SUN, SpaceStyle.PULSAR, SpaceStyle.BLACK_HOLE, SpaceStyle.COMET)) {
            val restyle = UniverseBeams.restyled(planet.role, look)
            assertEquals(look, restyle)
            // drawn at the planned sphere: the shader's radius times the look's own scale
            assertEquals("$look", UniverseBeams.radius(planet, restyle),
                UniverseBeams.shaderRadius(planet, restyle) * look.bodyScale, 1e-5f)
            assertEquals("$look: no growth past its sphere", planet.sphere, UniverseBeams.radius(planet, restyle), 1e-6f)
        }
        assertEquals("a black hole with no disk", UniverseLooks.EMPTY_GALAXY, UniverseLooks.of(planet, SpaceStyle.BLACK_HOLE))
        assertEquals("a planet look, unringed", 1.2f * planet.sphere, UniverseBeams.radius(planet, SpaceStyle.ROCKY.takeIf { planet.role != UniverseRole.ROCKY } ?: SpaceStyle.GAS_GIANT), 1e-6f)
    }

    // a folder with the Suns look: its planets are drawn as suns but light nothing; the lights stay the
    // stars and the home, as iOS's (GraphUniverseScene.swift:293-303)
    @Test fun onlyStarsAndTheHomeLightTheOthers() {
        val b = plan.bodies
        val restylable = setOf(UniverseRole.GAS_GIANT, UniverseRole.ROCKY, UniverseRole.MOON, UniverseRole.PULSAR)
        val galaxy = b.indices.filter { b[it].role == UniverseRole.GALAXY }.maxByOrNull { g -> b.count { it.galaxy == g && it.role in restylable } }!!
        val folder = book.folders.first { it.id.equals(b[galaxy].id, ignoreCase = true) }
        val scene = MapScene.universe(plan, looks = mapOf(folder.id to SpaceStyle.SUN))
        val tree = scene.tree
        // the renderer's looks (GlMapRenderer's bodies): each node's look, restyled where its code says so
        val looks = FloatArray(tree.nodeCount) { k ->
            val body = b[tree.order[k]]
            val drawn = SpaceStyle.entries.first { it.code == tree.groups[k].toInt() }
            UniverseLooks.of(body, UniverseBeams.restyled(body.role, drawn))
        }
        val bodies = SpaceBodies(tree, scene.nodeRadius).apply { this.looks = looks }
        val drawnAsSuns = (0 until tree.nodeCount).count { tree.groups[it].toInt() == SpaceStyle.SUN.code }
        val stars = (0 until tree.nodeCount).filter { b[tree.order[it]].role == UniverseRole.STAR || b[tree.order[it]].role == UniverseRole.HOME }
        assertTrue("some planets are drawn as suns", drawnAsSuns > stars.size)
        assertTrue("the sample has lights", stars.isNotEmpty())
        assertEquals("the lights are the stars and the home only", stars.toSet(), bodies.lightNodes.toSet())
    }
}
