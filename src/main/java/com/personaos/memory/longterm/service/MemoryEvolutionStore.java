package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.config.MemoryProperties;
import com.personaos.memory.longterm.mapper.*;
import com.personaos.memory.longterm.model.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

/** One merge cluster or forgetting decision is one transaction, including evidence,
 * deterministic profile and audit. Similarity/network work must finish before entry. */
@Service
@RequiredArgsConstructor
public class MemoryEvolutionStore {
    private final MemoryItemMapper items;
    private final MemoryEvidenceMapper evidence;
    private final MemoryEvolutionLogMapper logs;
    private final MemoryProfileProjector profiles;

    /**
     * @param observed immutable-content snapshots used for similarity computation
     * @param action exact or similar merge audit action
     * @param similarity recorded threshold
     * @param strategy recorded similarity strategy
     * @return number superseded, or zero if the source snapshots no longer match
     */
    @Transactional
    public int merge(List<MemoryItem> observed,String action,double similarity,String strategy) {
        if (observed.size()<2) return 0;
        MemoryItem hint=observed.get(0);
        lockSubject(hint);
        List<Long> ids=observed.stream().map(MemoryItem::getId).distinct().sorted().toList();
        List<MemoryItem> current=items.selectList(new LambdaQueryWrapper<MemoryItem>().in(MemoryItem::getId,ids)
                .orderByAsc(MemoryItem::getId).last("FOR UPDATE")).stream().filter(i->ids.contains(i.getId())).toList();
        if (current.size()!=ids.size()) return 0;
        for (MemoryItem item:current) {
            MemoryItem original=observed.stream().filter(i->i.getId().equals(item.getId())).findFirst().orElseThrow();
            if (!"ACTIVE".equals(item.getStatus()) || !sameScope(hint,item) || !Objects.equals(item.getContent(),original.getContent())) return 0;
            // Never automatically absorb an explicitly confirmed, different fact.
            if ("MERGE_SIMILAR".equals(action) && confirmed(item)) return 0;
        }
        // Similarity was measured against the original cluster centre, not every pair.
        // A concurrent source increment must not silently select a different centre.
        MemoryItem keep="MERGE_SIMILAR".equals(action)
                ? current.stream().filter(i->i.getId().equals(hint.getId())).findFirst().orElseThrow()
                : current.stream().min(Comparator.comparing((MemoryItem i)->!confirmed(i))
                .thenComparingDouble(i->-score(i.getConfidenceScore()))
                .thenComparingInt(i->-count(i.getSourceCount())).thenComparing(MemoryItem::getId)).orElseThrow();
        List<Long> from=ids.stream().filter(id->!id.equals(keep.getId())).toList();
        int unkeyed=0;
        List<Map<String,Object>> snapshots=new ArrayList<>();
        for (MemoryItem item:current) {
            unkeyed+=Math.max(0,count(item.getSourceCount())-evidence.countSources(item.getId()));
            var snapshot=new LinkedHashMap<String,Object>();
            snapshot.put("id",item.getId()); snapshot.put("content",item.getContent());
            snapshot.put("attributes",item.getAttributesJson()); snapshot.put("sourceCount",item.getSourceCount());
            snapshots.add(snapshot);
        }
        // Copy distinct sources, retaining original attachments on superseded history for audit.
        evidence.copyDistinctEvidence(from,keep.getId());
        int sources=Math.max(1,unkeyed+evidence.countSources(keep.getId()));
        for (Long id:from) requireOne(items.changeStatus(id,"SUPERSEDED",LocalDateTime.now()));
        double confidence=current.stream().mapToDouble(i->confirmed(i)?1.0:score(i.getConfidenceScore())).max().orElse(0);
        requireOne(items.mergeMetadata(keep.getId(),sources,confidence,Map.of()));
        audit(action,keep.getId(),Map.of("keptId",keep.getId(),"supersededIds",from,"similarity",similarity,
                "strategy",Objects.toString(strategy,"unknown"),"originalItems",snapshots));
        profiles.refreshAfterMutation(keep);
        return from.size();
    }

    /** Re-read under locks so owner confirmation and fresh recall can prevent forgetting. */
    @Transactional
    public boolean forget(MemoryItem hint,MemoryProperties.Forget config) {
        lockSubject(hint);
        MemoryItem item=items.selectList(new LambdaQueryWrapper<MemoryItem>().eq(MemoryItem::getId,hint.getId()).last("FOR UPDATE"))
                .stream().filter(i->i.getId().equals(hint.getId())).findFirst().orElse(null);
        LocalDateTime now=LocalDateTime.now();
        if (item==null || !"ACTIVE".equals(item.getStatus()) || confirmed(item) || item.getCreatedAt()==null
                || !item.getCreatedAt().isBefore(now.minusDays(Math.max(1,config.getMinAgeDays())))) return false;
        double importance=clamp(score(item.getImportanceScore()));
        double confidence=clamp(score(item.getConfidenceScore()));
        long days=item.getLastAccessedAt()==null?Long.MAX_VALUE:Math.max(0,Duration.between(item.getLastAccessedAt(),now).toDays());
        double access=days==Long.MAX_VALUE?0:(days<=7?1:Math.exp(-(days-7)/20.0));
        double relevance=Math.min(1,count(item.getSourceCount())/5.0);
        double total=config.getWeightImportance()*importance+config.getWeightConfidence()*confidence
                +config.getWeightAccess()*access+config.getWeightRelevance()*relevance;
        if (!Double.isFinite(total) || total>=config.getForgetThreshold()) return false;
        requireOne(items.changeStatus(item.getId(),"EXPIRED",now));
        audit("FORGET",item.getId(),Map.of("retentionScore",total,"importance",importance,"confidence",confidence,
                "access",access,"relevance",relevance,"threshold",config.getForgetThreshold()));
        profiles.refreshAfterMutation(item);
        return true;
    }

    private void lockSubject(MemoryItem item) { items.lockSubject(item.getOwnerId(),item.getSubjectType(),item.getSubjectId()); }
    static boolean sameScope(MemoryItem a,MemoryItem b) {
        return Objects.equals(a.getOwnerId(),b.getOwnerId()) && Objects.equals(a.getSubjectType(),b.getSubjectType())
                && Objects.equals(a.getSubjectId(),b.getSubjectId()) && Objects.equals(a.getMemoryType(),b.getMemoryType())
                && Objects.equals(a.getScopeType(),b.getScopeType()) && Objects.equals(a.getScopeId(),b.getScopeId());
    }
    private boolean confirmed(MemoryItem item) { return item.getAttributesJson()!=null && Boolean.TRUE.equals(item.getAttributesJson().get("ownerConfirmed")); }
    private int count(Integer value) { return value==null?0:value; }
    private double score(Double value) { return value==null?0:value; }
    private double clamp(double value) { return Math.max(0,Math.min(1,value)); }
    private void requireOne(int count) { if(count!=1) throw new IllegalStateException("memory mutation lost its row"); }
    private void audit(String action,Long id,Map<String,Object> detail) {
        requireOne(logs.insert(MemoryEvolutionLog.builder().action(action).memoryId(id).detailJson(detail).createdAt(LocalDateTime.now()).build()));
    }
}
