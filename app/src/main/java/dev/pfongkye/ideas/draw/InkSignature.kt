package dev.pfongkye.ideas.draw

import androidx.ink.strokes.Stroke
import dev.pfongkye.ideas.pdf.NormalizedSignature
import dev.pfongkye.ideas.pdf.Pt
import dev.pfongkye.ideas.pdf.SignatureGeometry

/**
 * The only place where strokes drawn on the signature pad become stored points. The pad works in world units (dp):
 * the pointer transform divides pixels by the screen density, like [InkDrawing.draw] multiplies by it. This reads
 * the dp positions Ink recorded and hands them to [SignatureGeometry.normalize], which is tested on the JVM, so
 * nothing depends on the density.
 */
object InkSignature {
    fun pointsDp(strokes: List<Stroke>): List<List<Pt>> = strokes.map { stroke ->
        List(stroke.inputs.size) { i -> stroke.inputs.get(i).let { Pt(it.x, it.y) } }
    }

    fun normalize(strokes: List<DrawnStroke>): NormalizedSignature? =
        SignatureGeometry.normalize(pointsDp(strokes.map { it.stroke }))
}
