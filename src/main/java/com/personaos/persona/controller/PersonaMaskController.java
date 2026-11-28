package com.personaos.persona.controller;

import com.personaos.config.PersonaProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 人设面具（Persona Mask）查询接口。
 *
 * <p>一期仅暴露配置中的默认面具，后续可扩展为多面具切换与运行时覆盖。</p>
 */
@RestController
@RequestMapping("/api/persona/masks")
@RequiredArgsConstructor
public class PersonaMaskController {

    private final PersonaProperties personaProperties;

    /**
     * 列出可用的人设面具。
     *
     * @return 当前至少包含一条来自配置的 default 面具
     */
    @GetMapping
    public List<PersonaMaskView> listMasks() {
        PersonaProperties.PersonaConfig persona = personaProperties.getPersona();
        return List.of(new PersonaMaskView(
                "default",
                persona.getName(),
                persona.getStyle(),
                persona.getRules(),
                true
        ));
    }

    /**
     * 人设面具视图。
     *
     * @param id 面具 ID
     * @param name 显示名称
     * @param style 风格描述
     * @param rules 行为规则列表
     * @param active 是否当前激活
     */
    public record PersonaMaskView(
            String id,
            String name,
            String style,
            List<String> rules,
            boolean active
    ) {
    }
}
