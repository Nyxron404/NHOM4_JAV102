package controllers;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpServletResponseWrapper;

@WebListener
public class ActuatorApi implements ServletContextListener {

    private static final String METRICS_KEY =
            "SERVLET_ACTUATOR_METRICS";

    private static final Gson gson =
            new GsonBuilder().setPrettyPrinting().create();

    private static final AtomicLong REQUEST_COUNT =
            new AtomicLong(0);

    private static final AtomicLong ERROR_COUNT =
            new AtomicLong(0);

    private static final AtomicLong TOTAL_TIME =
            new AtomicLong(0);

    // =====================================================
    // APPLICATION INITIALIZATION
    // =====================================================

    @Override
    public void contextInitialized(ServletContextEvent event) {

        event.getServletContext().setAttribute(
                METRICS_KEY, this
        );

        event.getServletContext().log(
                "Servlet Actuator initialized"
        );
    }

    @Override
    public void contextDestroyed(ServletContextEvent event) {

        event.getServletContext().log(
                "Servlet Actuator stopped"
        );
    }

    // =====================================================
    // HTTP METRICS FILTER
    // =====================================================

    @WebFilter("/*")
    public static class MetricsFilter implements Filter {

        @Override
        public void init(FilterConfig config) {
        }

        @Override
        public void doFilter(
                ServletRequest request,
                ServletResponse response,
                FilterChain chain
        ) throws IOException, ServletException {

            long start = System.nanoTime();

            REQUEST_COUNT.incrementAndGet();

            StatusWrapper wrapper =
                    new StatusWrapper(
                            (HttpServletResponse) response
                    );

            try {

                chain.doFilter(request, wrapper);

            } finally {

                long elapsed =
                        System.nanoTime() - start;

                TOTAL_TIME.addAndGet(elapsed);

                if (wrapper.getStatus() >= 400) {
                    ERROR_COUNT.incrementAndGet();
                }
            }
        }

        @Override
        public void destroy() {
        }
    }

    // =====================================================
    // HTTP RESPONSE STATUS WRAPPER
    // =====================================================

    public static class StatusWrapper
            extends HttpServletResponseWrapper {

        private int status = SC_OK;

        public StatusWrapper(HttpServletResponse response) {
            super(response);
        }

        @Override
        public void setStatus(int status) {

            this.status = status;
            super.setStatus(status);
        }

        @Override
        public void sendError(int status) throws IOException {

            this.status = status;
            super.sendError(status);
        }

        @Override
        public void sendError(
                int status,
                String message
        ) throws IOException {

            this.status = status;
            super.sendError(status, message);
        }

        @Override
        public int getStatus() {
            return status;
        }
    }

    // =====================================================
    // ACTUATOR SERVLET
    // =====================================================

    @WebServlet("/actuator/*")
    public static class ActuatorServlet extends HttpServlet {

        @Override
        protected void doGet(
                HttpServletRequest request,
                HttpServletResponse response
        ) throws IOException {

            String path = request.getPathInfo();

            if (path == null || "/".equals(path)) {
                writeJson(response, getEndpoints());
                return;
            }

            try {

                switch (path) {

                    case "/health":
                        handleHealth(response);
                        break;

                    case "/info":
                        handleInfo(response);
                        break;

                    case "/metrics":
                        handleMetrics(response);
                        break;

                    case "/prometheus":
                        handlePrometheus(response);
                        break;

                    case "/threads":
                        handleThreads(response);
                        break;

                    case "/env":
                        handleEnvironment(response);
                        break;

                    default:

                        if (path.startsWith("/metrics/")) {

                            String name = path.substring(
                                    "/metrics/".length()
                            );

                            handleMetricDetail(name, response);

                        } else {

                            response.sendError(404);
                        }
                }

            } catch (Exception e) {

                getServletContext().log(
                        "Actuator error", e
                );

                if (!response.isCommitted()) {
                    response.sendError(500);
                }
            }
        }

        // =================================================
        // ENDPOINT LIST
        // =================================================

        private Map<String, Object> getEndpoints() {

            Map<String, Object> result =
                    new LinkedHashMap<>();

            result.put("health", "/actuator/health");
            result.put("info", "/actuator/info");
            result.put("metrics", "/actuator/metrics");
            result.put("prometheus", "/actuator/prometheus");
            result.put("threads", "/actuator/threads");
            result.put("env", "/actuator/env");

            return result;
        }

        // =================================================
        // HEALTH
        // =================================================

        private void handleHealth(
                HttpServletResponse response
        ) throws IOException {

            Runtime runtime = Runtime.getRuntime();

            long used = runtime.totalMemory()
                    - runtime.freeMemory();

            long max = runtime.maxMemory();

            double usage = max > 0
                    ? (double) used / max
                    : 0;

            boolean memoryUp = usage < 0.90;

            Map<String, Object> result =
                    new LinkedHashMap<>();

            result.put(
                    "status",
                    memoryUp ? "UP" : "DOWN"
            );

            Map<String, Object> components =
                    new LinkedHashMap<>();

            Map<String, Object> jvm =
                    new LinkedHashMap<>();

            jvm.put("status", "UP");

            Map<String, Object> memory =
                    new LinkedHashMap<>();

            memory.put(
                    "status",
                    memoryUp ? "UP" : "DOWN"
            );

            memory.put("used", used);
            memory.put("max", max);

            memory.put(
                    "usagePercent",
                    Math.round(usage * 10000.0) / 100.0
            );

            components.put("jvm", jvm);
            components.put("memory", memory);

            result.put("components", components);

            response.setStatus(
                    memoryUp ? 200 : 503
            );

            writeJson(response, result);
        }

        // =================================================
        // INFO
        // =================================================

        private void handleInfo(
                HttpServletResponse response
        ) throws IOException {

            Map<String, Object> result =
                    new LinkedHashMap<>();

            Map<String, Object> app =
                    new LinkedHashMap<>();

            app.put("name", "My Java WebApp");
            app.put("version", "1.0.0");
            app.put("framework", "Servlet/JSP");

            Map<String, Object> java =
                    new LinkedHashMap<>();

            java.put(
                    "version",
                    System.getProperty("java.version")
            );

            java.put(
                    "vendor",
                    System.getProperty("java.vendor")
            );

            result.put("app", app);
            result.put("java", java);

            writeJson(response, result);
        }

        // =================================================
        // METRICS
        // =================================================

        private Map<String, Object> getMetrics() {

            Map<String, Object> result =
                    new LinkedHashMap<>();

            Runtime runtime = Runtime.getRuntime();

            MemoryMXBean memory =
                    ManagementFactory.getMemoryMXBean();

            ThreadMXBean threads =
                    ManagementFactory.getThreadMXBean();

            result.put(
                    "http.server.requests",
                    REQUEST_COUNT.get()
            );

            result.put(
                    "http.server.errors",
                    ERROR_COUNT.get()
            );

            result.put(
                    "http.server.duration.total",
                    TOTAL_TIME.get() / 1000000.0
            );

            long requests = REQUEST_COUNT.get();

            // Thời gian xử lý trung bình mỗi request (ms)
            result.put(
                    "http.server.duration.avg",
                    requests > 0
                            ? Math.round(TOTAL_TIME.get() / 1000.0 / requests) / 1000.0
                            : 0
            );

            result.put(
                    "jvm.memory.used",
                    memory.getHeapMemoryUsage().getUsed()
            );

            result.put(
                    "jvm.memory.max",
                    memory.getHeapMemoryUsage().getMax()
            );

            result.put(
                    "jvm.threads.live",
                    threads.getThreadCount()
            );

            result.put(
                    "jvm.threads.daemon",
                    threads.getDaemonThreadCount()
            );

            result.put(
                    "system.cpu.count",
                    runtime.availableProcessors()
            );

            result.put(
                    "jvm.uptime",
                    ManagementFactory
                            .getRuntimeMXBean()
                            .getUptime()
            );

            return result;
        }

        private void handleMetrics(
                HttpServletResponse response
        ) throws IOException {

            writeJson(response, getMetrics());
        }

        // =================================================
        // METRIC DETAIL
        // =================================================

        private void handleMetricDetail(
                String name,
                HttpServletResponse response
        ) throws IOException {

            Object value = getMetrics().get(name);

            if (value == null) {
                response.sendError(404);
                return;
            }

            Map<String, Object> result =
                    new LinkedHashMap<>();

            result.put("name", name);
            result.put("value", value);

            writeJson(response, result);
        }

        // =================================================
        // PROMETHEUS
        // =================================================

        private void handlePrometheus(
                HttpServletResponse response
        ) throws IOException {

            response.setContentType(
                    "text/plain; version=0.0.4; charset=UTF-8"
            );

            Map<String, Object> metrics = getMetrics();

            for (Map.Entry<String, Object> entry :
                    metrics.entrySet()) {

                String name = entry.getKey()
                        .replace(".", "_")
                        .replace("-", "_");

                response.getWriter().println(
                        "# TYPE " + name + " gauge"
                );

                response.getWriter().println(
                        name + " " + entry.getValue()
                );
            }
        }

        // =================================================
        // THREADS
        // =================================================

        private void handleThreads(
                HttpServletResponse response
        ) throws IOException {

            ThreadMXBean bean =
                    ManagementFactory.getThreadMXBean();

            Map<String, Object> result =
                    new LinkedHashMap<>();

            result.put(
                    "threadCount",
                    bean.getThreadCount()
            );

            result.put(
                    "daemonCount",
                    bean.getDaemonThreadCount()
            );

            result.put(
                    "peakThreadCount",
                    bean.getPeakThreadCount()
            );

            // Gson không đọc được field private của ThreadInfo (Java 17+ chặn reflection
            // vào module java.management) -> tự chuyển sang Map đơn giản.
            java.util.List<Map<String, Object>> threads =
                    new java.util.ArrayList<>();

            for (ThreadInfo info : bean.dumpAllThreads(false, false)) {

                if (info == null) {
                    continue;
                }

                Map<String, Object> t = new LinkedHashMap<>();
                t.put("id", info.getThreadId());
                t.put("name", info.getThreadName());
                t.put("state", String.valueOf(info.getThreadState()));
                t.put("daemon", info.isDaemon());
                t.put("priority", info.getPriority());
                t.put("blockedCount", info.getBlockedCount());
                t.put("waitedCount", info.getWaitedCount());
                t.put("lockName", info.getLockName());
                threads.add(t);
            }

            result.put("threads", threads);

            writeJson(response, result);
        }

        // =================================================
        // ENVIRONMENT
        // =================================================

        private void handleEnvironment(
                HttpServletResponse response
        ) throws IOException {

            Map<String, Object> result =
                    new LinkedHashMap<>();

            result.put(
                    "java.version",
                    System.getProperty("java.version")
            );

            result.put(
                    "java.vendor",
                    System.getProperty("java.vendor")
            );

            result.put(
                    "os.name",
                    System.getProperty("os.name")
            );

            result.put(
                    "os.arch",
                    System.getProperty("os.arch")
            );

            result.put(
                    "available.processors",
                    Runtime.getRuntime().availableProcessors()
            );

            writeJson(response, result);
        }

        // =================================================
        // JSON RESPONSE
        // =================================================

        private void writeJson(
                HttpServletResponse response,
                Object data
        ) throws IOException {

            response.setContentType("application/json");
            response.setCharacterEncoding("UTF-8");

            response.getWriter().write(
                    gson.toJson(data)
            );
        }
    }
}