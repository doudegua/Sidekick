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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * 真实模型对话的契约测试：需要 API key。
 * <p>
 * 没配 key 时整条测试跳过，不拖累普通构建；配了（环境变量或 agent/.env）才会真的调一次模型。
 * 它的价值是验证"成功路径"：assistant 文本能取出来、turn/end 是 completed。
 * 升级 DSH 版本后这条必须跟着跑。
 */
class DshRealPromptTest {

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("有 API key：真实对话能拿到 assistant 文本并正常结束")
    void realPrompt() {
        Path repo = Path.of("..").toAbsolutePath().normalize();
        Path agent = repo.resolve("agent");
        Assumptions.assumeTrue(
                Files.isDirectory(agent.resolve("node_modules/@deepseek-ai/dsh")),
                "agent/ 依赖未安装，先在 agent 下 pnpm install");

        Path keyFile = agent.resolve(".env");
        boolean hasEnvKey = System.getenv("DEEPSEEK_API_KEY") != null
                && !System.getenv("DEEPSEEK_API_KEY").isBlank();
        Assumptions.assumeTrue(hasEnvKey || Files.isRegularFile(keyFile),
                "没有 DEEPSEEK_API_KEY（环境变量或 agent/.env），跳过真实对话测试");

        AgentDshProperties cfg = new AgentDshProperties();
        cfg.setRoot(agent.toString());
        cfg.setNodeBin(findNode24());
        cfg.setEntry(agent.resolve("node_modules/@deepseek-ai/dsh/lib/bin.js").toString());
        cfg.setHome(tempDir.resolve("home").toString());
        cfg.setPatch(agent.resolve("cordis.patch.yml").toString());
        cfg.setWorkspace(tempDir.resolve("workspace").toString());
        cfg.setSystemPromptFile(agent.resolve("prompts/system.md").toString());
        // 不直接读 key 的值；交给 DSH 客户端按 apiKeyFile 解析，避免测试里出现明文
        cfg.setApiKey(hasEnvKey ? System.getenv("DEEPSEEK_API_KEY") : "");
        cfg.setApiKeyFile(keyFile.toString());
        cfg.setStartupTimeout(Duration.ofSeconds(30));
        cfg.setTaskTimeout(Duration.ofSeconds(120));

        AgentRunResult result = new DshAgentRunner(cfg)
                .run("junit-real-" + System.nanoTime(), "请只回复两个字：收到");

        assertEquals(AgentRunResult.Status.SUCCESS, result.status(), "真实对话失败: " + result.error());
        assertNotNull(result.text());
        assertFalse(result.text().isBlank(), "assistant 文本为空，说明事件解析有问题");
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
                // 落回 PATH 上的 node
            }
        }
        return "node";
    }
}
