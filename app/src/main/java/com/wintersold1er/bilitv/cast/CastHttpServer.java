package com.wintersold1er.bilitv.cast;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 投屏控制面 HTTP 服务（裸 {@link ServerSocket}，零第三方依赖——Cling 已 EOL，
 * 任务禁新增依赖）。承载设备描述/SCPD（GET）、SOAP 控制（POST）、事件订阅
 * （SUBSCRIBE/UNSUBSCRIBE）三类路由；请求解析委托纯函数 {@link SoapMessage}。
 *
 * <p>线程模型：accept 循环单线程（1s 轮询 stopped 标志可中断）+ cached
 * 线程池逐连接处理（控制点并发极低）。每连接「请求→响应→关闭」（响应恒带
 * Connection: close——控制点栈（Platinum/OkHttp）均兼容短连接，避免 keep-alive
 * 半开连接占线程）。读超时 30s 防畸形连接挂死线程。
 *
 * <p>端口策略：优先固定 18080（LOCATION 可预期）；被占时退回系统临时端口
 * （服务仍可用，LOCATION 用实际端口）。
 */
public final class CastHttpServer {

    private static final String TAG = "BiliTV.CastHttp";
    private static final Charset UTF_8 = Charset.forName("UTF-8");
    /** 头部块上限（防畸形超长头打爆内存）。 */
    private static final int MAX_HEADER_BYTES = 16 * 1024;
    /** 请求体上限（SOAP/DIDL 元数据足够）。 */
    private static final int MAX_BODY_BYTES = 1024 * 1024;
    private static final int READ_TIMEOUT_MS = 30_000;
    /** 期望端口（任务规格建议值）。 */
    public static final int PREFERRED_PORT = 18080;

    /** 路由响应：状态行 + 内容类型 + 体 + 附加头（SUBSCRIBE 的 SID/TIMEOUT 等）。 */
    public static final class Response {
        public final int status;
        public final String contentType;
        public final byte[] body;
        public final Map<String, String> extraHeaders;

        public Response(int status, String contentType, byte[] body,
                        Map<String, String> extraHeaders) {
            this.status = status;
            this.contentType = contentType;
            this.body = body == null ? new byte[0] : body;
            this.extraHeaders = extraHeaders == null ? null : extraHeaders;
        }

        public static Response xml(int status, String xml) {
            return new Response(status, "text/xml; charset=\"utf-8\"",
                    xml.getBytes(UTF_8), null);
        }

        public static Response empty(int status) {
            return new Response(status, "text/xml; charset=\"utf-8\"", new byte[0], null);
        }
    }

    /** 业务路由（DlnaCastService 实现）：解析后的请求 → 响应；null → 404。 */
    public interface Router {
        Response route(SoapMessage.HttpRequest request);
    }

    private final Router router;
    private final int preferredPort;
    private ServerSocket serverSocket;
    private ExecutorService executor;
    private Thread acceptThread;
    private volatile boolean running;
    private int actualPort = -1;

    public CastHttpServer(Router router, int preferredPort) {
        this.router = router;
        this.preferredPort = preferredPort;
    }

    /** 实际监听端口（start 后有效；绑定失败退临时端口）。 */
    public int getActualPort() {
        return actualPort;
    }

    /** 启动服务；两端口均绑定失败 → 抛 IOException（服务层降级：仅 SSDP 无 HTTP）。 */
    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        serverSocket = bind(preferredPort);
        if (serverSocket == null) {
            Log.w(TAG, "port " + preferredPort + " busy, falling back to ephemeral port");
            serverSocket = bind(0);
        }
        if (serverSocket == null) {
            throw new IOException("cannot bind any port for cast HTTP server");
        }
        actualPort = serverSocket.getLocalPort();
        executor = Executors.newCachedThreadPool(new ThreadFactory() {
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "bilitv-cast-http");
                t.setDaemon(true);
                return t;
            }
        });
        running = true;
        acceptThread = new Thread(this::acceptLoop, "bilitv-cast-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();
        Log.i(TAG, "cast HTTP server listening on port " + actualPort);
    }

    private static ServerSocket bind(int port) {
        try {
            ServerSocket ss = new ServerSocket();
            ss.bind(new InetSocketAddress("0.0.0.0", port));
            return ss;
        } catch (BindException e) {
            return null;
        } catch (IOException e) {
            return null;
        }
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket socket = serverSocket.accept();
                executor.execute(() -> handleConnection(socket));
            } catch (SocketTimeoutException e) {
                // 未设 soTimeout 时不会触发；防御
            } catch (IOException e) {
                if (running) {
                    Log.w(TAG, "accept loop error", e);
                }
            }
        }
    }

    private void handleConnection(Socket socket) {
        try {
            socket.setSoTimeout(READ_TIMEOUT_MS);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            // 1) 读头部块（\r\n\r\n 止；宽容 \n\n）
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int b;
            int consecutiveNewlines = 0;
            while ((b = in.read()) != -1) {
                head.write(b);
                if (b == '\n') {
                    consecutiveNewlines++;
                    if (consecutiveNewlines >= 2 && head.size() > 4) {
                        break;
                    }
                } else if (b != '\r') {
                    consecutiveNewlines = 0;
                }
                if (head.size() > MAX_HEADER_BYTES) {
                    writeSimple(out, 431, "Request Header Fields Too Large", null);
                    return;
                }
            }
            if (head.size() == 0) {
                return; // 对端直接关闭（端口探测等），静默
            }
            String headText = head.toString("UTF-8");

            // 2) Expect: 100-continue（部分控制点栈先发请求头试探）
            if (headText.toLowerCase(Locale.US).contains("expect: 100-continue")) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(UTF_8));
                out.flush();
            }

            // 3) 读 Content-Length 体
            String body = "";
            int contentLength = parseContentLength(headText);
            if (contentLength > 0) {
                if (contentLength > MAX_BODY_BYTES) {
                    writeSimple(out, 413, "Payload Too Large", null);
                    return;
                }
                byte[] bodyBytes = new byte[contentLength];
                int read = 0;
                while (read < contentLength) {
                    int n = in.read(bodyBytes, read, contentLength - read);
                    if (n <= 0) {
                        break;
                    }
                    read += n;
                }
                body = new String(bodyBytes, 0, read, UTF_8);
            }

            // 4) 解析 + 路由
            String raw = headText + "\r\n\r\n" + body;
            SoapMessage.HttpRequest request = SoapMessage.parseHttpRequest(raw);
            if (request == null) {
                writeSimple(out, 400, "Bad Request", null);
                return;
            }
            Response response;
            try {
                response = router.route(request);
            } catch (RuntimeException e) {
                Log.e(TAG, "route error " + request.method + " " + request.path, e);
                response = new Response(500, "text/plain; charset=\"utf-8\"",
                        "Internal Error".getBytes(UTF_8), null);
            }
            if (response == null) {
                response = new Response(404, "text/plain; charset=\"utf-8\"",
                        "Not Found".getBytes(UTF_8), null);
            }
            writeResponse(out, response);
        } catch (SocketTimeoutException e) {
            Log.d(TAG, "connection read timeout");
        } catch (IOException e) {
            Log.d(TAG, "connection io error: " + e.getMessage());
        } catch (RuntimeException e) {
            Log.e(TAG, "connection handler error", e);
        } finally {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 关闭失败无需处理
            }
        }
    }

    private static int parseContentLength(String headText) {
        for (String line : headText.split("\\r?\\n")) {
            int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            if (line.substring(0, colon).trim().equalsIgnoreCase("content-length")) {
                try {
                    return Integer.parseInt(line.substring(colon + 1).trim());
                } catch (NumberFormatException e) {
                    return -1;
                }
            }
        }
        return -1;
    }

    private static void writeResponse(OutputStream out, Response response) throws IOException {
        StringBuilder sb = new StringBuilder(256);
        sb.append("HTTP/1.1 ").append(response.status).append(' ')
                .append(reasonPhrase(response.status)).append("\r\n");
        sb.append("CONTENT-TYPE: ").append(response.contentType).append("\r\n");
        sb.append("CONTENT-LENGTH: ").append(response.body.length).append("\r\n");
        sb.append("CONNECTION: close\r\n");
        if (response.extraHeaders != null) {
            for (Map.Entry<String, String> e : response.extraHeaders.entrySet()) {
                sb.append(e.getKey()).append(": ").append(e.getValue()).append("\r\n");
            }
        }
        sb.append("\r\n");
        out.write(sb.toString().getBytes(UTF_8));
        if (response.body.length > 0) {
            out.write(response.body);
        }
        out.flush();
    }

    private static void writeSimple(OutputStream out, int status, String reason,
                                    byte[] body) throws IOException {
        Response response = new Response(status, "text/plain; charset=\"utf-8\"",
                body == null ? reason.getBytes(UTF_8) : body, null);
        writeResponse(out, response);
    }

    private static String reasonPhrase(int status) {
        switch (status) {
            case 200:
                return "OK";
            case 400:
                return "Bad Request";
            case 404:
                return "Not Found";
            case 405:
                return "Method Not Allowed";
            case 412:
                return "Precondition Failed";
            case 413:
                return "Payload Too Large";
            case 431:
                return "Request Header Fields Too Large";
            case 500:
                return "Internal Server Error";
            case 501:
                return "Not Implemented";
            case 503:
                return "Service Unavailable";
            default:
                return "OK";
        }
    }

    /** 停止服务（幂等）：关监听 + 中断 accept + 关线程池。 */
    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
            // 关闭异常无需处理
        }
        if (acceptThread != null) {
            acceptThread.interrupt();
            try {
                acceptThread.join(2000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (executor != null) {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(2, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        actualPort = -1;
        Log.i(TAG, "cast HTTP server stopped");
    }
}