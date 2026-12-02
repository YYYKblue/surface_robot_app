package cn.surface.operator

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import cn.surface.operator.core.OperatorState
import cn.surface.operator.core.packet
import cn.surface.operator.ui.WaterDashboard
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w380dp-h780dp-port-xhdpi")
class WaterDashboardUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()

    @Test fun compactDashboardDisplaysBilingualReadingsAndClearsExpiredValues() {
        var state by mutableStateOf(OperatorState(connected=true,demo=true,receivedAt=100,now=100,
            telemetry=packet("water_quality" to packet(
                "ph" to packet("status" to "ok","value" to 0),
                "ec" to packet("status" to "range_required","value" to 4200,"temperature_c" to 23.5,"tds_ppm" to 0),
                "chlorine" to packet("status" to "ok","value" to .65),
                "turbidity" to packet("status" to "stale","value" to 3.25)))))
        compose.runOnIdle {
            compose.activity.setContent {MaterialTheme {WaterDashboard(state,Modifier.fillMaxSize())}}
        }
        compose.onNodeWithText("水质监测").assertIsDisplayed()
        compose.onNodeWithText("Water Quality").assertIsDisplayed()
        compose.onNodeWithText("模拟数据 / Simulation").assertIsDisplayed()
        compose.onNodeWithTag("water-valid-count").assertTextEquals("2 / 4")
        compose.onNodeWithTag("water-value-ph").assertTextEquals("0.00")
        compose.onNodeWithText("Conductivity").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Cell constant required").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("水温 / Temperature").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0 ppm").assertIsDisplayed()
        compose.onNodeWithTag("water-value-ec").assertTextEquals("—  μS/cm")
        compose.onNodeWithTag("water-value-chlorine").performScrollTo().assertTextEquals("0.65  mg/L")
        compose.onNodeWithText("Sample expired").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("water-value-turbidity").assertTextEquals("—  NTU")

        compose.runOnIdle {state=state.copy(now=900)}
        compose.onNodeWithTag("water-valid-count").assertTextEquals("0 / 4")
        compose.onAllNodesWithText("No live telemetry").assertCountEquals(4)
        compose.onNodeWithTag("water-value-ph").assertTextEquals("—")
        compose.onNodeWithTag("water-value-chlorine").assertTextEquals("—  mg/L")
        compose.onAllNodesWithText("0 ppm").assertCountEquals(0)
    }
}
