package cn.surface.operator

import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import cn.surface.operator.core.*
import cn.surface.operator.ui.NetworkLatencyLabel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="w1024dp-h720dp-land-xhdpi")
class NetworkLatencyUiTest {
    @get:Rule val compose=createAndroidComposeRule<MainActivity>()
    @Test fun independentLabelsShowLevelsAndDiscardNumbersOnTimeoutDisconnectAndDemo() {
        var surface by mutableStateOf(LatencySnapshot(LatencyLevel.HEALTHY,25.0))
        var under by mutableStateOf(LatencySnapshot(LatencyLevel.ACCEPTABLE,150.0))
        compose.runOnIdle {compose.activity.setContent {MaterialTheme {Column {
            NetworkLatencyLabel(surface,"水面")
            NetworkLatencyLabel(under,"水下")
        }}}}
        compose.onNodeWithText("水面网络 RTT：25.0 ms · 健康").assertIsDisplayed()
        compose.onNodeWithText("水下网络 RTT：150.0 ms · 可接受").assertIsDisplayed()
        compose.onNodeWithTag("latency-水面").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription,"HEALTHY"))
        compose.runOnIdle {under=LatencySnapshot(LatencyLevel.TIMEOUT)}
        compose.onNodeWithText("水下网络 RTT：超时（≥250 ms 未回复）").assertIsDisplayed()
        compose.onNodeWithText("水面网络 RTT：25.0 ms · 健康").assertIsDisplayed()
        compose.runOnIdle {surface=LatencySnapshot();under=LatencySnapshot.MOCK}
        compose.onNodeWithText("水面网络 RTT：未连接").assertIsDisplayed()
        compose.onNodeWithText("水下网络 RTT：模拟模式").assertIsDisplayed()
        compose.onNodeWithText("150.0",substring=true).assertDoesNotExist()
        compose.onNodeWithText("25.0",substring=true).assertDoesNotExist()
    }
}
