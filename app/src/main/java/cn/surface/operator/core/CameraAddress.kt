package cn.surface.operator.core

import java.net.URI

const val DEFAULT_G11_URL="rtsp://192.168.1.84:8554/stream=0"

fun usbCameraUrl(controlUrl:String):String {
    val control=URI(controlUrl)
    require(control.scheme in setOf("ws","wss") && !control.host.isNullOrBlank())
    return URI("rtsp",null,control.host,8554,"/usb",null,null).toASCIIString()
}

fun g11CameraUrl(address:String):String {
    val value=address.trim()
    require(value.isNotEmpty() && value.none(Char::isWhitespace)) {"请输入有效的 G11 IP 或 RTSP 地址"}
    val candidate=if("://" in value) value else {
        val host=if(':' in value && !value.startsWith("[")) "[$value]" else value
        "rtsp://$host:8554/stream=0"
    }
    val uri=URI(candidate)
    require(uri.scheme.equals("rtsp",ignoreCase=true) && !uri.host.isNullOrBlank() &&
        uri.userInfo==null && uri.fragment==null && (uri.port==-1 || uri.port in 1..65535)) {
        "请输入免登录 RTSP 地址，端口需在 1–65535"
    }
    return "rtsp:"+uri.rawSchemeSpecificPart
}
