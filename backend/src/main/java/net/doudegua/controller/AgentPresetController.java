package net.doudegua.controller;

import net.doudegua.entity.RestBean;
import net.doudegua.agent.AgentPreset;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 数字员工目录。前端用它渲染"选哪个员工"。
 */
@RestController
@RequestMapping("/api/agent/presets")
public class AgentPresetController {

    @GetMapping
    public RestBean<List<Map<String, Object>>> presets() {
        return RestBean.success(Arrays.stream(AgentPreset.values()).map(AgentPreset::toVo).toList());
    }
}
