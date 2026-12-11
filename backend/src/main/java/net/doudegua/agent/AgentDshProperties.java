package net.doudegua.agent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * DSH 子进程的运行参数。
 * <p>
 * 路径全部可配，默认值按"在 backend/ 下用 mvn spring-boot:run 启动"来算
 * （{@code user.dir} 是 backend/，{@code agent/} 在它的上一级）。
 * 换启动方式时用环境变量覆盖，不要改代码。
 * <p>
 * 用 Lombok 而不是手写 setter：Spring Boot 的配置绑定认的是标准 JavaBean setter，
 * Lombok 生成的和手写的一模一样，没有必要为了省一个依赖把类撑到两百行。
 */
@Data
@ConfigurationProperties(prefix = "agent.dsh")
public class AgentDshProperties {

    /**
     * 启动 dsh 用的 Node 可执行文件。
     * <p>
     * 必须是 Node 24.9+：DSH 的入口用了 {@code import.meta.main}，
     * 在更低版本上 CLI 会静默不执行、退出码还是 0 —— 不显式指定路径的话，
     * 很容易在 PATH 里拿到旧版本，然后表现为"子进程正常退出但没有任何输出"。
     */
    private String nodeBin;

    /** agent/ 目录，其它相对路径都以它为基准。 */
    private String root;

    /** dsh 的 CLI 入口（node_modules/@deepseek-ai/dsh/lib/bin.js）。 */
    private String entry;

    /** DSH_HOME：profile 与 session 落盘的位置。 */
    private String home;

    /** 项目自己的 patch 文件。 */
    private String patch;

    /** 子进程的工作目录，也是 initialize 时的 cwd。 */
    private String workspace;

    /** 系统提示词文件，内容通过 DSH_SYSTEM_PROMPT 传给子进程。 */
    private String systemPromptFile;

    /**
     * DeepSeek API Key。空字符串表示继续看 {@link #apiKeyFile}。
     * <p>
     * 优先用环境变量注入（部署），本地开发回退读文件。
     */
    private String apiKey = "";

    /**
     * 存放 key 的文件（默认 agent/.env），只在 {@link #apiKey} 为空时读取。
     * <p>
     * 目的是让 IDEA 里直接点运行也能跑，不必先配环境变量；文件本身被 gitignore 挡住。
     */
    private String apiKeyFile;

    /**
     * MCP server 的启动脚本（默认 mcp-server/run.sh）。
     * 走脚本而不是直接写 java -jar，是因为 MCP 子进程的环境会被清洗，
     * 命令行里只留一个绝对路径最省事。
     */
    private String mcpCommand;

    /** MCP server 回调后端内部接口用的基址 */
    private String backendUrl = "http://127.0.0.1:8080";

    /**
     * 内部接口服务令牌，同时传给 MCP server。
     * 默认值只适合本地；部署时用 AGENT_SERVICE_TOKEN 覆盖，且必须和 MCP 侧一致。
     */
    private String serviceToken = "local-dev-agent-token";

    private String provider = "deepseek-official";
    private String model = "deepseek-flash";

    /** initialize 的等待上限。 */
    private Duration startupTimeout = Duration.ofSeconds(30);

    /** 单个任务的等待上限。到点直接杀进程：协议没有 cancel。 */
    private Duration taskTimeout = Duration.ofSeconds(120);
}
