package cn.surface.operator.ui

import android.view.SurfaceView
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import cn.surface.operator.core.DEFAULT_G11_URL
import cn.surface.operator.core.g11CameraUrl
import cn.surface.operator.core.usbCameraUrl
import kotlinx.coroutines.delay

@Composable internal fun CameraPage(controlUrl:String,offline:Boolean) {
    var g11 by rememberSaveable {mutableStateOf(DEFAULT_G11_URL)}
    val usb=remember(controlUrl) {runCatching {usbCameraUrl(controlUrl)}.getOrNull()}
    Text("摄像头",style=MaterialTheme.typography.headlineSmall,color=Ink)
    if(offline) Text("模拟或后台模式下暂停视频连接",color=Muted)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if(maxWidth>=760.dp) Row(horizontalArrangement=Arrangement.spacedBy(16.dp)) {
            UsbCameraFeed(usb,offline,Modifier.weight(1f))
            CameraFeed("G11 前向摄像头",offline,Modifier.weight(1f),key=controlUrl,resolve={g11CameraUrl(g11)}) {
                CameraAddressInput(g11,{g11=it})
            }
        } else Column(verticalArrangement=Arrangement.spacedBy(16.dp)) {
            UsbCameraFeed(usb,offline)
            CameraFeed("G11 前向摄像头",offline,key=controlUrl,resolve={g11CameraUrl(g11)}) {
                CameraAddressInput(g11,{g11=it})
            }
        }
    }
}

@Composable private fun UsbCameraFeed(address:String?,offline:Boolean,modifier:Modifier=Modifier) {
    CameraFeed("Nano USB 摄像头",offline,modifier,key=address,resolve={requireNotNull(address)}) {
        Text(address ?: "请先设置有效的 Nano 地址",color=Muted)
    }
}

@Composable private fun CameraAddressInput(value:String,change:(String)->Unit) {
    OutlinedTextField(value,change,Modifier.fillMaxWidth(),label={Text("G11 IP 或 RTSP 地址")},
        singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Uri))
}

@OptIn(UnstableApi::class)
@Composable private fun CameraFeed(title:String,offline:Boolean,modifier:Modifier=Modifier,key:String?,
    resolve:()->String,input:(@Composable ()->Unit)?=null) {
    val context=LocalContext.current
    var address by remember(key,offline) {mutableStateOf<String?>(null)}
    var failure by remember(key,offline) {mutableStateOf<String?>(null)}
    var size by remember(address) {mutableStateOf(VideoSize.UNKNOWN)}
    var firstFrame by remember(address) {mutableStateOf(false)}
    var player by remember {mutableStateOf<ExoPlayer?>(null)}

    DisposableEffect(address) {
        val current=address?.let {url ->
            ExoPlayer.Builder(context).build().apply {
                volume=0f
                addListener(object:Player.Listener {
                    override fun onRenderedFirstFrame() {firstFrame=true}
                    override fun onVideoSizeChanged(videoSize:VideoSize) {size=videoSize}
                    override fun onPlaybackStateChanged(playbackState:Int) {
                        if(playbackState==Player.STATE_ENDED) {
                            failure="视频流已结束，请重新连接"
                            address=null
                        }
                    }
                    override fun onPlayerError(error:PlaybackException) {
                        failure="视频断开 · ${error.errorCodeName}"
                        address=null
                    }
                })
                setMediaSource(RtspMediaSource.Factory().setForceUseRtpTcp(true)
                    .setTimeoutMs(7000).createMediaSource(MediaItem.fromUri(url)))
                prepare()
                playWhenReady=true
            }
        }
        player=current
        onDispose {current?.release()}
    }
    LaunchedEffect(address,firstFrame) {
        if(address!=null && !firstFrame) {
            delay(10000)
            failure="等待首帧超时，请检查视频地址和网络"
            address=null
        }
    }

    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text(title,style=MaterialTheme.typography.titleMedium)
        input?.invoke()
        val aspect=if(size.width>0 && size.height>0)
            (size.width*size.pixelWidthHeightRatio/size.height).coerceIn(.25f,4f) else 16f/9
        Box(Modifier.fillMaxWidth().aspectRatio(aspect).background(Color(0xFF17252C)),
            contentAlignment=Alignment.Center) {
            val activePlayer=player
            if(address!=null && activePlayer!=null) key(activePlayer) {
                AndroidView(factory={ctx -> SurfaceView(ctx).also(activePlayer::setVideoSurfaceView)},
                    modifier=Modifier.fillMaxSize(),onRelease=activePlayer::clearVideoSurfaceView)
            }
            if(address==null || !firstFrame) Text(failure ?: if(address!=null) "等待视频首帧" else "视频未连接",
                color=Color.White,modifier=Modifier.padding(12.dp))
        }
        if(firstFrame && address!=null) Text("${size.width} × ${size.height}",color=Muted)
        if(address!=null) OutlinedButton({address=null;failure=null}) {Text("断开视频")}
        else Button({
            failure=null
            address=runCatching(resolve).getOrElse {failure="视频地址无效";null}
        },enabled=!offline) {Text("连接视频")}
    }
}
