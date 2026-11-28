package com.personaos.config;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * @author PersonaOS contributors
 */
@Configuration
public class MybatisPlusConfig {

    /**
     * MyBatis-Plus 核心拦截器
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        // 分页插件（核心）
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.POSTGRE_SQL);

        // 页码溢出不处理（返回空）
        pagination.setOverflow(false);
        // 单页最大限制（防止恶意查询）
        pagination.setMaxLimit(1000L);

        interceptor.addInnerInterceptor(pagination);

        return interceptor;
    }
}
