package com.personaos.approval.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.personaos.approval.model.DraftMessage;
import java.time.LocalDateTime;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

/**
 * 待审批草稿消息表的 MyBatis-Plus Mapper。
 *
 * <p>支撑草稿创建、状态流转与审批查询。
 */
@Mapper
public interface DraftMessageMapper extends BaseMapper<DraftMessage> {
  /**
   * 审批、拒绝共用数据库抢占；编辑内容在外发之前持久化。
   *
   * @param id 草稿 ID
   * @param status SENDING 或 REJECTED
   * @param content 编辑内容，null 保留原草稿
   * @param now 抢占时间，过期草稿不能被领取
   * @return 抢占成功为 1，已处理或过期为 0
   */
  @Update(
      "UPDATE draft_message SET status=#{status}, approved_at=#{now}, version=version+1,"
          + " send_attempt=CASE WHEN #{status}='SENDING' THEN gen_random_uuid()::text ELSE"
          + " send_attempt END, draft_content=COALESCE(#{content}, draft_content) WHERE"
          + " draft_id=#{id} AND status='PENDING' AND expires_at > #{now}")
  int claimPending(
      @Param("id") String id,
      @Param("status") String status,
      @Param("content") String content,
      @Param("now") LocalDateTime now);

  /** 管理页面同时比较版本；检查和领取是同一 SQL，避免点击旧页面覆盖新编辑。 */
  @Update(
      "UPDATE draft_message SET"
          + " status=#{status},approved_at=#{now},version=version+1,send_attempt=CASE WHEN"
          + " #{status}='SENDING' THEN gen_random_uuid()::text ELSE send_attempt"
          + " END,draft_content=COALESCE(#{content},draft_content) WHERE draft_id=#{id} AND"
          + " status='PENDING' AND expires_at>#{now} AND version=#{version}")
  int claimVersion(
      @Param("id") String id,
      @Param("status") String status,
      @Param("content") String content,
      @Param("now") LocalDateTime now,
      @Param("version") long version);

  /** 核对必须绑定具体发送尝试；确认未送达只重新开放审批，不直接发送。 */
  @Update(
      "UPDATE draft_message SET"
          + " status=#{status},version=version+1,handled_at=CURRENT_TIMESTAMP,expires_at=CASE WHEN"
          + " #{status}='PENDING' THEN #{expires} ELSE expires_at END WHERE draft_id=#{id} AND"
          + " status='SEND_UNCERTAIN' AND version=#{version} AND send_attempt=#{attempt}")
  int reconcileAttempt(
      @Param("id") String id,
      @Param("status") String status,
      @Param("version") long version,
      @Param("attempt") String attempt,
      @Param("expires") LocalDateTime expires);

  /** 发送完成必须仍属于同一次发送尝试；迟到网关响应不能覆盖核对后发起的新尝试。 */
  @Update(
      "UPDATE draft_message SET status=#{status},handled_at=#{now},version=version+1 "
          + "WHERE draft_id=#{id} AND status='SENDING' AND send_attempt=#{attempt}")
  int finishAttempt(
      @Param("id") String id,
      @Param("attempt") String attempt,
      @Param("status") String status,
      @Param("now") LocalDateTime now);

  /**
   * 状态比较并交换，过期扫描不能覆盖正在发送的草稿。
   *
   * @param id 草稿 ID
   * @param expected 预期状态
   * @param status 目标状态
   * @param now 处理时间
   * @return 更新成功为 1，状态已改变为 0
   */
  @Update(
      "UPDATE draft_message SET status=#{status}, handled_at=#{now} "
          + "WHERE draft_id=#{id} AND status=#{expected}")
  int transition(
      @Param("id") String id,
      @Param("expected") String expected,
      @Param("status") String status,
      @Param("now") LocalDateTime now);

  /**
   * 主人确认未发送后重新开放审批，同时刷新过期时间，不执行外发。
   *
   * @param id 草稿 ID
   * @param expiresAt 新审批过期时间
   * @return 更新成功为 1，否则为 0
   */
  @Update(
      "UPDATE draft_message SET status='PENDING', expires_at=#{expiresAt}, handled_at=NULL "
          + "WHERE draft_id=#{id} AND status='SEND_UNCERTAIN'")
  int reopenUnsent(@Param("id") String id, @Param("expiresAt") LocalDateTime expiresAt);

  /**
   * 崩溃后发送结果未知，只标记待核对，不自动重新发送。
   *
   * @param before 发送抢占时间上界
   * @return 被标记的草稿数量
   */
  @Update(
      "UPDATE draft_message SET status='SEND_UNCERTAIN' "
          + "WHERE status='SENDING' AND approved_at < #{before}")
  int markStaleSending(@Param("before") LocalDateTime before);

  /**
   * 查询已完成草稿但任务状态尚未同步的对账候选。
   *
   * @return 最多 200 条待补偿草稿
   */
  @Select(
      "SELECT d.* FROM draft_message d JOIN task_snapshot t ON d.task_id=t.task_id "
          + "WHERE d.status IN ('SENT','EDITED_AND_SENT','REJECTED','EXPIRED') "
          + "AND t.status IN ('RUNNING','SUSPENDED','RESUMED') ORDER BY d.created_at LIMIT 200")
  List<DraftMessage> findUnreconciled();
}
