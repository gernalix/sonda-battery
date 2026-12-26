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
        try {
            ui.waitUntil(20000) { ui.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Manca il testo «$label»", failure)
        }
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
        waitFor("96 / 97")
        tap("Corrente")
        ui.onNodeWithText("96 / 97").assertExists()
        tap("Analizza questo intervallo")
        waitFor("Stime Android")
        waitFor("Cambia")
        ui.onNodeWithText("24 h").assertIsDisplayed()
        tap("24 h")
        ui.waitUntil(20000) { ui.onAllNodes(hasText("24 h") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Cambia").assertDoesNotExist()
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

    @Test fun demoRegressionLinksToProcessEvidenceAndBack() {
        tap("Esplora con dati di esempio")
        waitFor("Demo · dati simulati")
        tap("Analisi")
        waitFor("Aumenti da verificare")
        ui.onAllNodes(hasText("Note") and hasClickAction()).onFirst().performScrollTo().performClick()
        waitFor("UID 10102")
        waitFor("Cambio di versione dell’app")
        waitFor("Thread nelle tracce")
        tap("Apri tracce CPU")
        waitFor("Tempo CPU totale")
        ui.onNodeWithContentDescription("Indietro").performClick()
        waitFor("UID 10102")
        tap("Esci dalla demo")
        waitFor("Avvia monitoraggio")
    }
}
