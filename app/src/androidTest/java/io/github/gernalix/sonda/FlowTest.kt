package io.github.gernalix.sonda

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlowTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun waitFor(label: String) {
        ui.waitUntil(20000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tap(label: String) {
        waitFor(label)
        val node = ui.onNode(hasText(label) and hasClickAction())
        if (label !in listOf("Stato", "Analisi", "Prove A/B", "Fonti", "Esci dalla demo")) node.performScrollTo()
        node.performClick()
    }

    @Test fun demonstrationHasChartsThreadsExperimentsAndDoesNotContaminateRealData() {
        waitFor("Sonda")
        tap("Esplora con dati di esempio")
        waitFor("Demo · dati simulati")
        tap("Analisi")
        waitFor("Stime Android")
        tap("Cronologia")
        waitFor("Temperatura")
        tap("Temperatura")
        ui.onNodeWithContentDescription("Lettura precedente").performScrollTo().performClick()
        tap("Consumi")
        tap("Processi e thread")
        waitFor("Tempo CPU totale")
        tap("Thread")
        waitFor("sync-worker")
        ui.onNodeWithContentDescription("Indietro").performClick()
        tap("Prove A/B")
        waitFor("Risparmio con B")
        tap("Esci dalla demo")
        waitFor("Avvia monitoraggio")
        tap("Fonti")
        waitFor("Archivio locale")
        ui.onNodeWithText("Archivio locale").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Esporta tutto in SQLite").assertIsNotEnabled()
    }
}
