package ru.tulsu.corpguide

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import ru.tulsu.corpguide.presentation.CorpGuide
import ru.tulsu.corpguide.presentation.GuideTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val services = (application as CorpGuideApp).services
        setContent { GuideTheme { CorpGuide(services) } }
    }
}
