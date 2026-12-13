package net.doudegua.agent;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * DSH 容器沙箱参数。
 * <p>
 * 和 worker 池是两条互斥的执行路径：
 * <ul>
 *   <li>沙箱模式：一任务一容器，隔离强、启动慢（每次 docker run），适合演示和不可信任务；</li>
 *   <li>池化模式：多会话共享宿主进程，省资源、启动快，但共享 workspace/shell。</li>
 * </ul>
 * 默认走池化；把 agent.sandbox.enabled 打开才走容器。
 */
@Data
@ConfigurationProperties(prefix = "agent.sandbox")
public class AgentSandboxProperties {

    private boolean enabled = false;

    /** 已构建好的沙箱镜像（见 sandbox/Dockerfile） */
    private String image = "agentic-dsh:0.1";

    private String dockerBin = "docker";

    /**
     * 宿主机上挂进容器的目录：workspace 可写、home 可写。
     * 仓库其它目录不挂载，容器里根本看不到 backend/frontend/.git。
     */
    private String workspace;

    private String home;

    /** 容器内 MCP server 回调后端用的地址（Docker Desktop 下走 host.docker.internal） */
    private String backendUrl = "http://host.docker.internal:8080";

    private String memory = "1g";

    private String cpus = "2";

    private int pidsLimit = 256;
}
