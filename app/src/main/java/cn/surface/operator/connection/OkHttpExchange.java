package cn.surface.operator.connection;

import okhttp3.Response;
import okhttp3.internal.connection.Exchange;

/** Fixed OkHttp 4.12.0 ABI bridge for the upgraded socket. No reflection or Kotlin visibility suppression. */
final class OkHttpExchange {
    private OkHttpExchange() {}
    static Exchange get(Response response) { return response.exchange(); }
}
