package dev.pfongkye.ideas.learn.curriculum

import android.content.res.AssetManager
import java.io.InputStream

/** Reads curriculum packs from the app assets. */
class AssetManagerCurriculumReader(private val assets: AssetManager) : CurriculumAssetReader {
    override fun open(path: String): InputStream = assets.open(path)
}
