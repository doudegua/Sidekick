package net.doudegua.agent;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * DSH 子进程缝合点的契约测试。
 * <p>
 * 不需要 API key：验证的是"进程能起来、JSON-RPC 能握手、事件能解析、终态能判断"，
 * 模型这一步故意让它失败，ASSERT 错误码是 MISSING_CREDENTIAL。
 * 有 key 的时候这条断言会失败 —— 那是需要另写一条真实对话测试的信号，不是这个测试的职责。
 * <p>
 * 依赖没装时直接跳过（Assumptions），不让普通构建因为环境没准备好而红。
 */
class DshHandshakeTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("没有 API key：握手成功，这一轮以 MISSING_CREDENTIAL 结束")
    void handshakeWithoutApiKey() {
        Path repo = Path.of("..").toAbsolutePath().normalize();
        Path agent = repo.resolve("agent");
        Assumptions.assumeTrue(
                Files.isDirectory(agent.resolve("node_modules/@deepseek-ai/dsh")),
                "agent/ 依赖未安装，先在 agent 下 pnpm install");

        AgentDshProperties cfg = new AgentDshProperties();
        cfg.setRoot(agent.toString());
        cfg.setNodeBin(findNode24());
        cfg.setEntry(agent.resolve("node_modules/@deepseek-ai/dsh/lib/bin.js").toString());
        cfg.setHome(tempDir.resolve("home").toString());
        cfg.setPatch(agent.resolve("cordis.patch.yml").toString());
        cfg.setWorkspace(tempDir.resolve("workspace").toString());
        cfg.setSystemPromptFile(agent.resolve("prompts/system.md").toString());
        // 显式清空：即使宿主环境里有 DEEPSEEK_API_KEY，这条路也必须走到"缺凭据"
        cfg.setApiKey("");
        cfg.setStartupTimeout(Duration.ofSeconds(30));
        cfg.setTaskTimeout(Duration.ofSeconds(90));

        AgentRunResult result = new DshAgentRunner(cfg).run("junit-" + System.nanoTime(), "你好，请回复 ok");

        assertEquals(AgentRunResult.Status.FAILED, result.status(),
                "没有 key 时应该是这一轮失败，而不是协议错误：" + result.error());
        assertEquals("MISSING_CREDENTIAL", result.errorCode());
        assertNotNull(result.error());
        assertTrue(result.durationMs() < 60_000, "一次失败轮不应该拖到分钟级");
    }

    private static String findNode24() {
        String fromEnv = System.getenv("AGENT_DSH_NODE_BIN");
        if (fromEnv != null && !fromEnv.isBlank()) {
            return fromEnv;
        }
        Path base = Path.of(System.getProperty("user.home"), ".nvm/versions/node");
        if (Files.isDirectory(base)) {
            try (Stream<Path> candidates = Files.list(base)) {
                return candidates
                        .filter(p -> p.getFileName().toString().startsWith("v24"))
                        .max((a, b) -> a.getFileName().toString().compareTo(b.getFileName().toString()))
                        .map(p -> p.resolve("bin/node").toString())
                        .orElse("node");
            } catch (Exception ignored) {
                // 落回 PATH 上的 node，让测试用真实的失败信息报出来
            }
        }
        return "node";
    }
}
