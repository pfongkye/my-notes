package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MermaidFencesTest {
    private val shown = listOf("graph TD\nA-->B")

    @Test
    fun removesMatchingFence() {
        val body = "Intro\n\n```mermaid\ngraph TD\nA-->B\n```\n\nOutro"
        assertEquals("Intro\n\nOutro", MermaidFences.strip(body, shown))
    }

    @Test
    fun matchIgnoresSurroundingWhitespace() {
        val body = "a\n```mermaid\n\ngraph TD\nA-->B\n\n```\nb"
        assertEquals("a\nb", MermaidFences.strip(body, listOf("  graph TD\nA-->B\n")))
    }

    @Test
    fun differingFenceIsKept() {
        val body = "a\n```mermaid\ngraph LR\nX-->Y\n```\nb"
        assertEquals(body, MermaidFences.strip(body, shown))
    }

    @Test
    fun noDiagramsKeepsEverything() {
        val body = "a\n```mermaid\ngraph TD\nA-->B\n```\nb"
        assertEquals(body, MermaidFences.strip(body, emptyList()))
    }

    @Test
    fun removesOnlyMatchingOfSeveralFences() {
        val body = "a\n```mermaid\ngraph TD\nA-->B\n```\nb\n```mermaid\nother\n```\nc"
        assertEquals("a\nb\n```mermaid\nother\n```\nc", MermaidFences.strip(body, shown))
    }

    @Test
    fun noFenceIsUnchanged() {
        val body = "Just text\n\n\n\nwith gaps"
        assertEquals(body, MermaidFences.strip(body, shown))
    }

    @Test
    fun unterminatedFenceIsKept() {
        val body = "Intro\n```mermaid\ngraph TD\nA-->B"
        assertEquals(body, MermaidFences.strip(body, shown))
    }

    @Test
    fun tildeAndCaseVariants() {
        val d = listOf("x")
        assertEquals("a\nb", MermaidFences.strip("a\n~~~mermaid\nx\n~~~\nb", d))
        assertEquals("a\nb", MermaidFences.strip("a\n```Mermaid\nx\n```\nb", d))
        assertEquals("a\nb", MermaidFences.strip("a\n````MERMAID\nx\n````\nb", d))
    }

    @Test
    fun otherFencesAreKept() {
        val body = "a\n```kotlin\nval x = 1\n```\nb\n```\nplain\n```\nc"
        assertEquals(body, MermaidFences.strip(body, shown))
    }

    @Test
    fun mixedKeepsOtherFences() {
        val body = "a\n```kotlin\nk\n```\n```mermaid\ngraph TD\nA-->B\n```\nb"
        assertEquals("a\n```kotlin\nk\n```\nb", MermaidFences.strip(body, shown))
    }

    @Test
    fun fenceNestedInAnotherFenceIsKept() {
        val body = "a\n````md\n```mermaid\ngraph TD\nA-->B\n```\n````\nb"
        assertEquals(body, MermaidFences.strip(body, shown))
    }

    @Test
    fun mermaidWordInTextIsKept() {
        val body = "Use mermaid for diagrams."
        assertEquals(body, MermaidFences.strip(body, shown))
    }

    @Test
    fun onlyFenceGivesEmpty() {
        assertEquals("", MermaidFences.strip("```mermaid\ngraph TD\nA-->B\n```", shown))
    }
}
