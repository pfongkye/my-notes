package dev.pfongkye.ideas.ai.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MermaidValidatorTest {
    private fun valid(raw: String): String {
        val check = MermaidValidator.check(raw)
        assertTrue("expected valid but was $check", check is MermaidCheck.Valid)
        return (check as MermaidCheck.Valid).source
    }

    private fun invalid(raw: String): String {
        val check = MermaidValidator.check(raw)
        assertTrue("expected invalid but was $check", check is MermaidCheck.Invalid)
        return (check as MermaidCheck.Invalid).reason
    }

    @Test
    fun plainFlowchartIsKept() {
        val src = "flowchart LR\n  A[Request] --> B[AI Gateway]\n  B --> C[AI provider]\n  B --> D[Cache]"
        assertEquals(src, valid(src))
    }

    @Test
    fun codeFenceAndLeadingMermaidWordAreStripped() {
        assertEquals("flowchart TD\n  A --> B", valid("```mermaid\nflowchart TD\n  A --> B\n```"))
        assertEquals("flowchart TD\n  A --> B", valid("```\nflowchart TD\n  A --> B\n```"))
        assertEquals("flowchart TD\n  A --> B", valid("mermaid\nflowchart TD\n  A --> B"))
        assertEquals("flowchart TD\n  A --> B", valid("mermaid flowchart TD\n  A --> B"))
    }

    @Test
    fun proseAroundTheFenceIsDropped() {
        assertEquals("graph LR\n  A --> B", valid("Here is the diagram:\n```mermaid\ngraph LR\n  A --> B\n```\nHope it helps"))
    }

    @Test
    fun missingDirectionDefaultsToTopDown() {
        assertEquals("flowchart TD\n  A --> B", valid("flowchart\n  A --> B"))
        assertEquals("graph TD\n  A --> B", valid("graph\n  A --> B"))
    }

    @Test
    fun badDirectionIsInvalid() {
        assertTrue(invalid("flowchart sideways\n  A --> B").contains("direction"))
    }

    @Test
    fun labelsWithParenthesesColonsAndAccentsAreQuoted() {
        assertEquals(
            "flowchart TD\n  A[\"Gateway (v2)\"] --> B[\"Fournisseur: IA\"]\n  B --> C[\"Équipe\"]",
            valid("flowchart TD\n  A[Gateway (v2)] --> B[Fournisseur: IA]\n  B --> C[Équipe]"),
        )
    }

    @Test
    fun roundAndDiamondShapesAreQuotedToo() {
        assertEquals(
            "flowchart TD\n  A(\"Start (now)\") --> B{\"Ok?: yes\"}",
            valid("flowchart TD\n  A(Start (now)) --> B{Ok?: yes}"),
        )
    }

    @Test
    fun doubleShapesKeepTheirDelimiters() {
        assertEquals("flowchart TD\n  A((Hub)) --> B([\"Stade: 1\"])", valid("flowchart TD\n  A((Hub)) --> B([Stade: 1])"))
    }

    @Test
    fun alreadyQuotedLabelsAreLeftAlone() {
        val src = "flowchart TD\n  A[\"Gateway (v2)\"] --> B[\"a]b\"]"
        assertEquals(src, valid(src))
    }

    @Test
    fun edgeLabelsAreQuotedWhenNeeded() {
        assertEquals("flowchart TD\n  A -->|\"oui (1)\"| B", valid("flowchart TD\n  A -->|oui (1)| B"))
        assertEquals("flowchart TD\n  A -->|yes| B", valid("flowchart TD\n  A -->|yes| B"))
    }

    @Test
    fun quotesInsideALabelBecomeApostrophes() {
        assertEquals("flowchart TD\n  A[\"say 'hi' (x)\"] --> B", valid("flowchart TD\n  A[say \"hi\" (x)] --> B"))
    }

    @Test
    fun otherArrowStylesCountAsEdges() {
        valid("flowchart TD\n  A --- B")
        valid("flowchart TD\n  A -.-> B")
        valid("flowchart TD\n  A ==> B")
        valid("flowchart TD\n  A --> B & C")
    }

    @Test
    fun unknownOrMissingHeaderIsInvalid() {
        assertTrue(invalid("A --> B").contains("header"))
        assertTrue(invalid("").contains("header"))
        assertTrue(invalid("pie\n  \"a\": 1").contains("header"))
    }

    @Test
    fun headerWithoutBodyIsInvalid() {
        assertTrue(invalid("flowchart TD").contains("no content"))
    }

    @Test
    fun flowchartWithoutAnEdgeIsInvalid() {
        assertTrue(invalid("flowchart TD\n  A[Gateway]\n  B[Provider]").contains("arrow"))
    }

    @Test
    fun unbalancedBracketsAreInvalid() {
        invalid("flowchart TD\n  A[Gateway --> B[Provider]")
        invalid("flowchart TD\n  A[Gateway]] --> B")
        invalid("flowchart TD\n  A[Gateway) --> B")
    }

    @Test
    fun unbalancedQuotesAreInvalid() {
        invalid("flowchart TD\n  A[\"Gateway] --> B")
        invalid("flowchart TD\n  A --> B[\"x]\"]\n  C[\"y --> D")
    }

    @Test
    fun tooManyNodesIsInvalid() {
        val lines = (1..MermaidValidator.MAX_NODES + 1).joinToString("\n") { "  N$it --> N${it + 1}" }
        assertTrue(invalid("flowchart TD\n$lines").contains("nodes") || invalid("flowchart TD\n$lines").contains("lines"))
        val few = (1..10).joinToString("\n") { "  N$it --> N${it + 1}" }
        valid("flowchart TD\n$few")
    }

    @Test
    fun tooLongIsInvalid() {
        val long = "flowchart TD\n  A[" + "x".repeat(MermaidValidator.MAX_CHARS) + "] --> B"
        assertTrue(invalid(long).contains("too long"))
    }

    @Test
    fun commentsAreDroppedAndDirectivesKept() {
        assertEquals(
            "flowchart TD\n  subgraph S[Group]\n  A --> B\n  end\n  style A fill:#f9f",
            valid("flowchart TD\n  %% note\n  subgraph S[Group]\n  A --> B\n  end\n  style A fill:#f9f"),
        )
    }

    @Test
    fun sequenceDiagramNeedsAMessage() {
        valid("sequenceDiagram\n  participant A\n  A->>B: Hello (world)\n  B-->>A: Salut")
        assertTrue(invalid("sequenceDiagram\n  participant A\n  participant B").contains("message"))
    }

    @Test
    fun mindmapNeedsABranch() {
        valid("mindmap\n  root((Ideas))\n    Voice\n    Draw")
        assertTrue(invalid("mindmap\n  root((Ideas))").contains("branch"))
    }

    @Test
    fun otherDiagramTypesAreAccepted() {
        valid("classDiagram\n  class Animal {\n    +name\n  }\n  Animal <|-- Dog")
        valid("stateDiagram-v2\n  [*] --> Idle\n  Idle --> Busy")
        valid("erDiagram\n  CUSTOMER ||--o{ ORDER : places")
    }

    @Test
    fun unbalancedBracketsInOtherTypesAreInvalid() {
        assertTrue(invalid("sequenceDiagram\n  A->>B: hi\n  Note over A: (oops").contains("brackets"))
        assertTrue(invalid("sequenceDiagram\n  A->>B: \"hi").contains("quotes"))
    }

    @Test
    fun linesStartingWithEndAreNodesNotDirectives() {
        assertEquals(
            "flowchart TD\n  A[Start] --> End[\"Fin (ok)\"]\n  End --> endpoint[API]",
            valid("flowchart TD\n  A[Start] --> End[Fin (ok)]\n  End --> endpoint[API]"),
        )
        assertEquals(
            "flowchart TD\n  End[\"Équipe\"] --> Z",
            valid("flowchart TD\n  End[Équipe] --> Z"),
        )
        assertEquals(
            "flowchart TD\n  subgraph S\n    A --> B\n  end",
            valid("flowchart TD\n  subgraph S\n    A --> B\n  end"),
        )
    }

    @Test
    fun proseStartingWithAHeaderWordIsNotTheHeader() {
        assertEquals(
            "flowchart TD\n  A --> B",
            valid("Graph of the process below:\nMindmap notes are not used.\nflowchart TD\n  A --> B"),
        )
        invalid("Graph of the process\n  A --> B")
    }

    @Test
    fun ocrDiagramWithBareNamesColonAndAlConfusionIsRepaired() {
        val out = valid(
            "flowchart LR\n  utilisateur --> Passerelle IA\n  Passerelle IA --> ex : LiteLLM\n" +
                "  Passerelle IA --> Al providers\n  Al providers --> AI providers",
        )
        assertEquals(
            "flowchart LR\n  utilisateur --> N1[\"Passerelle IA\"]\n  N1 --> N2[\"ex : LiteLLM\"]\n  N1 --> N3[\"AI providers\"]",
            out,
        )
        assertTrue(!out.contains("Al providers"))
        assertTrue(!Regex("""-->\s*[A-Za-z]+ [A-Za-z]""").containsMatchIn(out))
    }

    @Test
    fun sameBareNameGetsOneIdAndLabelIsWrittenOnce() {
        assertEquals(
            "flowchart TD\n  N1[\"Big Bang\"] --> N2[\"Next Step\"]\n  N2 --> N1",
            valid("flowchart TD\n  Big Bang --> Next Step\n  Next Step --> Big Bang"),
        )
    }

    @Test
    fun bareNameReusesIdOfExistingLabel() {
        assertEquals(
            "flowchart TD\n  G[Passerelle IA] --> B\n  B --> G",
            valid("flowchart TD\n  G[Passerelle IA] --> B\n  B --> Passerelle IA"),
        )
    }

    @Test
    fun generatedIdsAvoidExistingIds() {
        assertEquals(
            "flowchart TD\n  N1 --> N2[\"Two Words\"]",
            valid("flowchart TD\n  N1 --> Two Words"),
        )
    }

    @Test
    fun alIsKeptWhenNoAiIsWrittenElsewhere() {
        assertEquals(
            "flowchart TD\n  A --> N1[\"Al Capone\"]",
            valid("flowchart TD\n  A --> Al Capone"),
        )
    }

    @Test
    fun explicitSelfLoopsAndValidInputAreUnchanged() {
        val src = "flowchart TD\n  A --> A\n  B[\"Passerelle IA\"] -->|oui| C(Al)\n  C -- texte --> D"
        assertEquals(src, valid(src))
    }

    @Test
    fun chainWithRepeatedBareNameIsCollapsed() {
        assertEquals(
            "flowchart TD\n  A --> N1[\"Two Words\"] --> C",
            valid("flowchart TD\n  A --> Two Words --> Two Words --> C"),
        )
    }
}
