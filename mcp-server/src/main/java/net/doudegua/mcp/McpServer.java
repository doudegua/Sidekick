package net.doudegua.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * 极简 MCP server（stdio）。
 * <p>
 * DSH 的 mcp-client 会把它当子进程拉起，通过 stdin/stdout 交换
 * newline-delimited JSON-RPC 2.0。这里只实现 tools 能力需要的四个方法：
 * initialize、tools/list、tools/call、ping；其它方法按协议返回 -32601。
 * <p>
 * 工具执行时用服务令牌调后端的 /internal/agent/** 接口。agent 没有用户 JWT，
 * 它在系统里的身份是服务令牌；任务归属在 db_agent_task.user_id 里审计。
 * <p>
 * stdout 只放协议帧，日志一律写 stderr —— 混一行日志就会破坏 JSON-RPC 通道。
 */
public final class McpServer {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SERVER_NAME = "agentic-web-mcp";
    private static final String SERVER_VERSION = "0.1.0";
    /** dsh-mcp-client 实测使用这个协议版本 */
    private static final String PROTOCOL_VERSION = "2025-11-25";

    private final BackendClient backend;
    private final PrintStream out;

    private McpServer(BackendClient backend, PrintStream out) {
        this.backend = backend;
        this.out = out;
    }

    public static void main(String[] args) throws Exception {
        BackendClient backend = new BackendClient(
                System.getenv().getOrDefault("BACKEND_BASE_URL", "http://127.0.0.1:8080"),
                System.getenv("AGENT_TOKEN"));
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        McpServer server = new McpServer(backend, out);
        log("started, backend=" + backend.baseUrl());

        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode request;
            try {
                request = MAPPER.readTree(line);
            } catch (Exception e) {
                continue; // 畸形行按协议跳过
            }
            JsonNode id = request.get("id");
            String method = request.path("method").asText("");
            if (id == null || id.isNull()) {
                continue; // 通知（notifications/initialized 等）不需要响应
            }
            try {
                JsonNode result = switch (method) {
                    case "initialize" -> server.initialize(request.path("params"));
                    case "ping" -> MAPPER.createObjectNode();
                    case "tools/list" -> server.toolsList();
                    case "tools/call" -> server.toolsCall(request.path("params"));
                    default -> throw new RpcError(-32601, "unknown method: " + method);
                };
                server.respond(id, result, null);
            } catch (RpcError e) {
                server.respond(id, null, e);
            } catch (Exception e) {
                server.respond(id, null, new RpcError(-32603, String.valueOf(e.getMessage())));
            }
        }
    }

    private JsonNode initialize(JsonNode params) {
        String requested = params.path("protocolVersion").asText("");
        ObjectNode result = MAPPER.createObjectNode();
        result.put("protocolVersion", requested.isBlank() ? PROTOCOL_VERSION : requested);
        ObjectNode capabilities = result.putObject("capabilities");
        capabilities.putObject("tools");
        ObjectNode info = result.putObject("serverInfo");
        info.put("name", SERVER_NAME);
        info.put("version", SERVER_VERSION);
        return result;
    }

    private JsonNode toolsList() {
        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode tools = result.putArray("tools");

        ObjectNode lookupSchema = objectSchema();
        ObjectNode lookupProps = lookupSchema.putObject("properties");
        lookupProps.set("keyword", property("string", "用户名或邮箱的一部分"));
        lookupSchema.putArray("required").add("keyword");
        tools.add(tool("lookup_user",
                "按用户名或邮箱关键字查询账号，返回 id、用户名、邮箱、角色。用于客服/运营核对账号信息。",
                lookupSchema));

        ObjectNode tasksSchema = objectSchema();
        ObjectNode tasksProps = tasksSchema.putObject("properties");
        tasksProps.set("status", property("string", "可选，任务状态：PENDING/RUNNING/SUCCESS/FAILED/TIMEOUT/ERROR"));
        tasksProps.set("limit", property("integer", "可选，默认 10，最大 20"));
        tools.add(tool("list_agent_tasks",
                "查询最近的 agent 任务，可按状态过滤，返回任务 id、发起人、状态和结果摘要。",
                tasksSchema));

        ObjectNode accountSchema = objectSchema();
        ObjectNode accountProps = accountSchema.putObject("properties");
        accountProps.set("uid", property("integer", "用户 id"));
        accountSchema.putArray("required").add("uid");
        tools.add(tool("get_account",
                "按用户 id 查询账号资料快照（用户名、邮箱、角色、性别、简介）。",
                accountSchema));

        ObjectNode customerSchema = objectSchema();
        ObjectNode customerProps = customerSchema.putObject("properties");
        customerProps.set("customerId", property("integer", "客户 id"));
        customerSchema.putArray("required").add("customerId");
        tools.add(tool("get_customer_profile",
                "查询客户画像：姓名、脱敏手机号、城市、会员等级、是否 VIP、累计消费、最近活跃时间。",
                customerSchema));
        tools.add(tool("recent_orders",
                "查询客户最近 5 笔订单（订单号、商品、金额、状态、下单时间）。",
                customerSchema));
        tools.add(tool("open_tickets",
                "查询客户当前未结工单（最多 10 条，按时间倒序，含类型、状态、优先级、内容）。",
                customerSchema));

        ObjectNode daysSchema = objectSchema();
        ObjectNode daysProps = daysSchema.putObject("properties");
        daysProps.set("days", property("integer", "可选，统计最近多少天，默认 7，最大 90"));
        tools.add(tool("sales_summary",
                "查询最近 N 天的销售汇总和按天趋势：订单数、GMV、退款金额、客单价。用于回答经营分析问题。",
                daysSchema));
        tools.add(tool("channel_compare",
                "按渠道（淘宝/京东/抖音/小程序）对比最近 N 天的订单数、GMV、客单价、退款金额。",
                daysSchema));

        ObjectNode topSchema = objectSchema();
        ObjectNode topProps = topSchema.putObject("properties");
        topProps.set("days", property("integer", "可选，统计最近多少天，默认 7"));
        topProps.set("limit", property("integer", "可选，返回前几名，默认 8，最大 20"));
        tools.add(tool("top_products",
                "查询最近 N 天 GMV 最高的商品排行（商品名、订单数、GMV）。",
                topSchema));

        ObjectNode knowledgeSchema = objectSchema();
        ObjectNode knowledgeProps = knowledgeSchema.putObject("properties");
        knowledgeProps.set("query", property("string", "要检索的关键词，比如'七天无理由'、'退款政策'"));
        knowledgeProps.set("limit", property("integer", "可选，返回条数，默认 5"));
        knowledgeSchema.putArray("required").add("query");
        tools.add(tool("search_knowledge",
                "检索内部知识库（政策、话术、FAQ），返回标题/分类/摘要。回答政策类问题前先查，回答时注明来源。",
                knowledgeSchema));

        ObjectNode createTicketSchema = objectSchema();
        ObjectNode createTicketProps = createTicketSchema.putObject("properties");
        createTicketProps.set("customerId", property("integer", "客户 id"));
        createTicketProps.set("type", property("string", "工单类型：咨询/物流/售后/投诉"));
        createTicketProps.set("priority", property("integer", "优先级 1低 2中 3高，默认 1"));
        createTicketProps.set("content", property("string", "工单内容"));
        createTicketProps.set("orderId", property("integer", "可选，关联订单 id"));
        createTicketSchema.putArray("required").add("customerId").add("type").add("content");
        tools.add(tool("create_ticket",
                "创建客服工单。只有用户明确要求建单/跟进时才调用，不要在普通咨询里自动建单。",
                createTicketSchema));

        ObjectNode updateTicketSchema = objectSchema();
        ObjectNode updateTicketProps = updateTicketSchema.putObject("properties");
        updateTicketProps.set("ticketId", property("integer", "工单 id"));
        updateTicketProps.set("status", property("string", "目标状态：PROCESSING/RESOLVED/CLOSED/OPEN"));
        updateTicketProps.set("note", property("string", "可选，操作备注"));
        updateTicketSchema.putArray("required").add("ticketId").add("status");
        tools.add(tool("update_ticket_status",
                "修改工单状态，后端会校验状态机（OPEN->PROCESSING->RESOLVED->CLOSED 等）。"
                        + "只有用户明确要求处理/关闭工单时才调用。",
                updateTicketSchema));

        return result;
    }

    private JsonNode toolsCall(JsonNode params) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        try {
            String text = switch (name) {
                case "lookup_user" -> backend.get("/internal/agent/users?keyword="
                        + encode(args.path("keyword").asText(""))
                        + "&limit=" + args.path("limit").asInt(10));
                case "list_agent_tasks" -> backend.get("/internal/agent/tasks?status="
                        + encode(args.path("status").asText(""))
                        + "&limit=" + args.path("limit").asInt(10));
                case "get_account" -> backend.get("/internal/agent/account/" + args.path("uid").asInt(0));
                case "get_customer_profile" -> backend.get("/internal/agent/customer/"
                        + args.path("customerId").asLong(0));
                case "recent_orders" -> backend.get("/internal/agent/customer/"
                        + args.path("customerId").asLong(0) + "/orders");
                case "open_tickets" -> backend.get("/internal/agent/customer/"
                        + args.path("customerId").asLong(0) + "/tickets");
                case "sales_summary" -> backend.get("/internal/agent/sales/summary?days="
                        + args.path("days").asInt(7));
                case "channel_compare" -> backend.get("/internal/agent/sales/channels?days="
                        + args.path("days").asInt(7));
                case "top_products" -> backend.get("/internal/agent/sales/top-products?days="
                        + args.path("days").asInt(7) + "&limit=" + args.path("limit").asInt(8));
                case "search_knowledge" -> backend.get("/internal/agent/knowledge/search?keyword="
                        + encode(args.path("query").asText(""))
                        + "&limit=" + args.path("limit").asInt(5));
                case "create_ticket" -> backend.post("/internal/agent/tickets", createTicketBody(args));
                case "update_ticket_status" -> backend.post("/internal/agent/tickets/"
                        + args.path("ticketId").asLong(0) + "/status", updateTicketBody(args));
                default -> throw new RpcError(-32602, "unknown tool: " + name);
            };
            return toolResult(text, false);
        } catch (RpcError e) {
            throw e;
        } catch (Exception e) {
            return toolResult("工具调用失败: " + e.getMessage(), true);
        }
    }

    private JsonNode toolResult(String text, boolean isError) {
        ObjectNode result = MAPPER.createObjectNode();
        ArrayNode content = result.putArray("content");
        ObjectNode block = content.addObject();
        block.put("type", "text");
        block.put("text", text);
        result.put("isError", isError);
        return result;
    }

    private void respond(JsonNode id, JsonNode result, RpcError error) {
        ObjectNode frame = MAPPER.createObjectNode();
        frame.put("jsonrpc", "2.0");
        frame.set("id", id);
        if (error != null) {
            ObjectNode err = frame.putObject("error");
            err.put("code", error.code);
            err.put("message", error.getMessage());
        } else {
            frame.set("result", result);
        }
        try {
            out.println(MAPPER.writeValueAsString(frame));
        } catch (Exception e) {
            log("写协议帧失败: " + e.getMessage());
        }
    }

    private static ObjectNode objectSchema() {
        ObjectNode schema = MAPPER.createObjectNode();
        schema.put("type", "object");
        return schema;
    }

    private static ObjectNode tool(String name, String description, ObjectNode inputSchema) {
        ObjectNode tool = MAPPER.createObjectNode();
        tool.put("name", name);
        tool.put("description", description);
        tool.set("inputSchema", inputSchema);
        return tool;
    }

    private static ObjectNode property(String type, String description) {
        ObjectNode property = MAPPER.createObjectNode();
        property.put("type", type);
        property.put("description", description);
        return property;
    }

    private static String createTicketBody(JsonNode args) throws Exception {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("customerId", args.path("customerId").asLong(0));
        body.put("type", args.path("type").asText(""));
        body.put("priority", args.path("priority").asInt(1));
        body.put("content", args.path("content").asText(""));
        if (!args.path("orderId").isMissingNode() && !args.path("orderId").isNull()) {
            body.put("orderId", args.path("orderId").asLong());
        }
        return MAPPER.writeValueAsString(body);
    }

    private static String updateTicketBody(JsonNode args) throws Exception {
        ObjectNode body = MAPPER.createObjectNode();
        body.put("status", args.path("status").asText(""));
        if (!args.path("note").isMissingNode()) {
            body.put("note", args.path("note").asText(""));
        }
        return MAPPER.writeValueAsString(body);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static void log(String message) {
        System.err.println("[agentic-web-mcp] " + message);
    }

    /** 协议层错误；工具内部的失败走 isError=true 的 result，不走这里 */
    private static final class RpcError extends RuntimeException {
        private final int code;

        private RpcError(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    /** 调后端内部接口的小客户端 */
    private record BackendClient(String baseUrl, String token) {

        private static final HttpClient HTTP = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();

        String get(String path) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .GET();
            if (token != null && !token.isBlank()) {
                builder.header("X-Agent-Token", token);
            }
            HttpResponse<String> response = HTTP.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IllegalStateException("后端返回 HTTP " + response.statusCode() + ": " + response.body());
            }
            JsonNode root = MAPPER.readTree(response.body());
            if (root.path("code").asInt(-1) != 200) {
                throw new IllegalStateException("后端业务失败: " + root.path("message").asText());
            }
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root.path("data"));
        }

        String post(String path, String jsonBody) throws Exception {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + path))
                    .timeout(Duration.ofSeconds(15))
                    .header("Accept", "application/json")
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            if (token != null && !token.isBlank()) {
                builder.header("X-Agent-Token", token);
            }
            HttpResponse<String> response = HTTP.send(builder.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new IllegalStateException("后端返回 HTTP " + response.statusCode() + ": " + response.body());
            }
            JsonNode root = MAPPER.readTree(response.body());
            if (root.path("code").asInt(-1) != 200) {
                throw new IllegalStateException("后端业务失败: " + root.path("message").asText());
            }
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(root.path("data"));
        }
    }
}
