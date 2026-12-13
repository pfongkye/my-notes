package dev.pfongkye.ideas.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MermaidFencesTest {
    @Test
    fun removesSingleFence() {
        val body = "Intro\n\n```mermaid\ngraph TD\nA-->B\n```\n\nOutro"
        assertEquals("Intro\n\nOutro", MermaidFences.strip(body))
    }

    @Test
    fun removesMultipleFences() {
        val body = "a\n```mermaid\nx\n```\nb\n```mermaid\ny\n```\nc"
        assertEquals("a\nb\nc", MermaidFences.strip(body))
    }

    @Test
    fun noFenceIsUnchanged() {
        val body = "Just text\n\n\n\nwith gaps"
        assertEquals(body, MermaidFences.strip(body))
    }

    @Test
    fun unterminatedFenceIsKept() {
        val body = "Intro\n```mermaid\ngraph TD\nA-->B"
        assertEquals(body, MermaidFences.strip(body))
    }

    @Test
    fun tildeAndCaseVariants() {
        assertEquals("a\nb", MermaidFences.strip("a\n~~~mermaid\nx\n~~~\nb"))
        assertEquals("a\nb", MermaidFences.strip("a\n```Mermaid\nx\n```\nb"))
        assertEquals("a\nb", MermaidFences.strip("a\n````MERMAID\nx\n```\ny\n````\nb"))
    }

    @Test
    fun otherFencesAreKept() {
        val body = "a\n```kotlin\nval x = 1\n```\nb\n```\nplain\n```\nc"
        assertEquals(body, MermaidFences.strip(body))
    }

    @Test
    fun mixedKeepsOtherFences() {
        val body = "a\n```kotlin\nk\n```\n```mermaid\nm\n```\nb"
        assertEquals("a\n```kotlin\nk\n```\nb", MermaidFences.strip(body))
    }

    @Test
    fun mermaidWordInTextIsKept() {
        val body = "Use mermaid for diagrams."
        assertEquals(body, MermaidFences.strip(body))
    }

    @Test
    fun onlyFenceGivesEmpty() {
        assertEquals("", MermaidFences.strip("```mermaid\nx\n```"))
    }
}
