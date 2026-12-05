package com.jondude1.birdnetgo

import android.app.Application
import com.jondude1.birdnetgo.data.DetectionDb
import com.jondude1.birdnetgo.data.LabelStore
import com.jondude1.birdnetgo.data.Prefs
import com.jondude1.birdnetgo.data.SpeciesImages
import com.jondude1.birdnetgo.engine.ClipStore

class BirdApp : Application() {
    lateinit var prefs: Prefs
        private set
    lateinit var db: DetectionDb
        private set
    lateinit var labels: LabelStore
        private set
    lateinit var clips: ClipStore
        private set
    lateinit var images: SpeciesImages
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = Prefs(this)
        db = DetectionDb(this)
        labels = LabelStore(this, prefs)
        clips = ClipStore(this, db)
        images = SpeciesImages(this)
    }

    companion object {
        lateinit var instance: BirdApp
            private set
    }
}
