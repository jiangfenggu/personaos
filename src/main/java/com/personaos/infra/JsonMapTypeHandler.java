package com.personaos.infra;

import com.baomidou.mybatisplus.core.toolkit.StringUtils;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;

import java.sql.*;
import java.util.HashMap;
import java.util.Map;

/**
 * MyBatis TypeHandler：将 Map<String,Object> 转换为 JSON 存入数据库
 * 支持 PostgreSQL jsonb 或 MySQL json/text
 */
public class JsonMapTypeHandler extends BaseTypeHandler<Map<String, Object>> {

    private static final ObjectMapper objectMapper = new ObjectMapper();
    /**
     * 将 Map 序列化为 JSON 写入 JDBC 参数。
     *
     * @param ps PreparedStatement
     * @param i 参数下标
     * @param parameter Map 值
     * @param jdbcType JDBC 类型
     * @throws SQLException 写入失败
     */

    @Override
    public void setNonNullParameter(PreparedStatement ps, int i, Map<String, Object> parameter, JdbcType jdbcType) throws SQLException {
        try {
            // 1. 将 Map 转为 JSON 字符串
            String json = objectMapper.writeValueAsString(parameter);

            // 2. 使用 setObject 并指定类型为 OTHER
            // PostgreSQL 驱动会自动把 Types.OTHER 对应到数据库的 jsonb 字段
            ps.setObject(i, json, Types.OTHER);

        } catch (JsonProcessingException e) {
            throw new SQLException("Map 转 JSON 失败", e);
        }
    }
    /**
     * 从结果集按列名读取 JSON Map。
     *
     * @param rs 结果集
     * @param columnName 列名
     * @return Map，可为空
     * @throws SQLException 读取失败
     */

    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, String columnName) throws SQLException {
        String json = rs.getString(columnName);
        return parseJson(json);
    }
    /**
     * 从结果集按列下标读取 JSON Map。
     *
     * @param rs 结果集
     * @param columnIndex 列下标
     * @return Map，可为空
     * @throws SQLException 读取失败
     */

    @Override
    public Map<String, Object> getNullableResult(ResultSet rs, int columnIndex) throws SQLException {
        String json = rs.getString(columnIndex);
        return parseJson(json);
    }
    /**
     * 从存储过程语句按列下标读取 JSON Map。
     *
     * @param cs 可调用语句
     * @param columnIndex 列下标
     * @return Map，可为空
     * @throws SQLException 读取失败
     */

    @Override
    public Map<String, Object> getNullableResult(CallableStatement cs, int columnIndex) throws SQLException {
        String json = cs.getString(columnIndex);
        return parseJson(json);
    }
    /**
     * 解析输入数据（Json）。
     *
     * @param json 参数
     * @return 返回值
     * @throws SQLException 可能抛出
     */

    private Map<String, Object> parseJson(String json) throws SQLException {
        if (StringUtils.isEmpty(json)) {
            return new HashMap<>();
        }
        try {
            return objectMapper.readValue(json, Map.class);
        } catch (JsonProcessingException e) {
            throw new SQLException("JSON 转 Map 失败", e);
        }
    }
}
