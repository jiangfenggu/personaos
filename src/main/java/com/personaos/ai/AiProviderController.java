package com.personaos.ai;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * AI 提供方查询接口。
 *
 * <p>暴露当前进程内已注册的 {@link AiProvider} 列表及其能力与可用性，
 * 便于运维与前端做健康检查。</p>
 */
@RestController
@RequestMapping("/api/ai")
@RequiredArgsConstructor
public class AiProviderController {

    private final List<AiProvider> providers;

    /**
     * 列出全部 AI 提供方视图。
     *
     * <p>使用一条轻量 {@code health-check} 探测请求判断 {@link AiProvider#supports(AiRequest)}。</p>
     *
     * @return 提供方名称、路由、模型、是否云端、能力列表与是否可用
     */
    @GetMapping("/providers")
    public List<AiProviderView> listProviders() {
        AiRequest probe = AiRequest.cloudChat("", "health-check");
        return providers.stream()
                .map(provider -> new AiProviderView(
                        provider.providerName(),
                        provider.routeName(),
                        provider.model(),
                        provider.cloud(),
                        provider.capabilities().stream().map(Enum::name).toList(),
                        provider.supports(probe)
                ))
                .toList();
    }

    /**
     * 单个 AI 提供方的只读视图。
     *
     * @param name 提供方名称
     * @param route 路由名
     * @param model 当前模型
     * @param cloud 是否云端
     * @param capabilities 能力名列表
     * @param available 对探测请求是否可用
     */
    public record AiProviderView(
            String name,
            String route,
            String model,
            boolean cloud,
            List<String> capabilities,
            boolean available
    ) {
    }
}
