package net.doudegua.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

/**
 * DSH 子进程的运行参数。
 * <p>
 * 路径全部可配，默认值按"在 backend/ 下用 mvn spring-boot:run 启动"来算
 * （{@code user.dir} 是 backend/，{@code agent/} 在它的上一级）。
 * 换启动方式时用环境变量覆盖，不要改代码。
 */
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

    /** DeepSeek API Key。空字符串表示不注入，交给子进程自己报缺凭据。 */
    private String apiKey = "";

    private String provider = "deepseek-official";
    private String model = "deepseek-flash";

    /** initialize 的等待上限。 */
    private Duration startupTimeout = Duration.ofSeconds(30);

    /** 单个任务的等待上限。到点直接杀进程：协议没有 cancel。 */
    private Duration taskTimeout = Duration.ofSeconds(120);

    public String getNodeBin() {
        return nodeBin;
    }

    public void setNodeBin(String nodeBin) {
        this.nodeBin = nodeBin;
    }

    public String getRoot() {
        return root;
    }

    public void setRoot(String root) {
        this.root = root;
    }

    public String getEntry() {
        return entry;
    }

    public void setEntry(String entry) {
        this.entry = entry;
    }

    public String getHome() {
        return home;
    }

    public void setHome(String home) {
        this.home = home;
    }

    public String getPatch() {
        return patch;
    }

    public void setPatch(String patch) {
        this.patch = patch;
    }

    public String getWorkspace() {
        return workspace;
    }

    public void setWorkspace(String workspace) {
        this.workspace = workspace;
    }

    public String getSystemPromptFile() {
        return systemPromptFile;
    }

    public void setSystemPromptFile(String systemPromptFile) {
        this.systemPromptFile = systemPromptFile;
    }

    public String getApiKey() {
        return apiKey;
    }

    public void setApiKey(String apiKey) {
        this.apiKey = apiKey;
    }

    public String getProvider() {
        return provider;
    }

    public void setProvider(String provider) {
        this.provider = provider;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public Duration getStartupTimeout() {
        return startupTimeout;
    }

    public void setStartupTimeout(Duration startupTimeout) {
        this.startupTimeout = startupTimeout;
    }

    public Duration getTaskTimeout() {
        return taskTimeout;
    }

    public void setTaskTimeout(Duration taskTimeout) {
        this.taskTimeout = taskTimeout;
    }
}
