package com.personaos.memory.longterm.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.personaos.memory.longterm.mapper.MemoryItemMapper;
import com.personaos.memory.longterm.mapper.MemoryEvidenceMapper;
import com.personaos.memory.longterm.model.MemoryItem;
import com.personaos.memory.longterm.model.MemoryEvidence;
import com.personaos.memory.longterm.model.MemorySubject;
import com.personaos.model.IncomingMessage;
import com.personaos.owner.OwnerIdentityService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import java.util.*;

/** Facts, distinct evidence, source counts and deterministic profile commit together.
 * Extraction and external analysis belong outside this short, subject-serialized transaction. */
@Service
@RequiredArgsConstructor
public class MemoryFactStore {
    private final MemoryItemMapper items;
    private final MemoryEvidenceMapper evidence;
    private final OwnerIdentityService owners;
    private final MemorySubjectResolver resolver;
    private final MemoryProfileProjector profiles;

    /**
     * @param subject trusted resolved subject
     * @param message source observation
     * @param chatId stable persisted chat ID; null means an independent unkeyed observation
     * @param facts already extracted and sensitivity-filtered facts
     * @param excerpt redacted evidence preview
     * @return whether a new observation changed the facts projection
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean remember(MemorySubject subject, IncomingMessage message, Long chatId, List<String> facts, String excerpt) {
        items.lockSubject(subject.ownerId(),subject.subjectType(),subject.subjectId());
        // Match access tracking's ID order before touching several existing facts. New
        // uncommitted rows cannot appear in concurrent recall updates.
        if (!facts.isEmpty()) items.selectList(new LambdaQueryWrapper<MemoryItem>()
                .eq(MemoryItem::getOwnerId,subject.ownerId()).eq(MemoryItem::getSubjectType,subject.subjectType())
                .eq(MemoryItem::getSubjectId,subject.subjectId()).eq(MemoryItem::getStatus,"ACTIVE")
                .in(MemoryItem::getContent,facts).orderByAsc(MemoryItem::getId).last("FOR UPDATE"));
        List<Long> changed = new ArrayList<>();
        for (String fact : new LinkedHashSet<>(facts)) {
            String scopeType = message.isGroup() ? "SESSION" : "USER";
            String scopeId = resolver.scopeIdFor(message);
            MemoryItem item = find(subject,scopeType,scopeId,fact);
            if (item == null) {
                var created = MemoryItem.builder().ownerId(subject.ownerId()).subjectType(subject.subjectType()).subjectId(subject.subjectId())
                        .memoryType("FACT").scopeType(scopeType).scopeId(scopeId).content(fact).summary(fact)
                        .importanceScore(fact.contains("不要") || fact.contains("记住") || fact.contains("以后") ? 0.9 : 0.8)
                        .attributesJson(Map.of("channel",owners.normalizeChannel(message.getChannel()),
                                "fromId",Objects.toString(message.getFromId(),""),"fromName",Objects.toString(message.getFromName(),""),
                                "sourceRule","heuristic-explicit-fact")).build();
                if (items.insertFactIfAbsent(created) == 1) item = created;
                else item = find(subject,scopeType,scopeId,fact);
                // A hash collision or rogue concurrent writer must never silently reuse another fact.
                if (item == null) throw new IllegalStateException("active fact identity conflict");
            }
            boolean newSource = chatId == null || evidence.insertIfAbsent(MemoryEvidence.builder().memoryId(item.getId())
                    .evidenceType("CHAT_MESSAGE").evidenceId(chatId.toString()).evidenceExcerpt(excerpt).build()) == 1;
            if (newSource) {
                if (items.acceptSource(item.getId()) != 1) throw new IllegalStateException("fact changed during observation");
                changed.add(item.getId());
            }
        }
        if (!changed.isEmpty()) profiles.rebuildProfile(subject,message,changed);
        return !changed.isEmpty();
    }

    private MemoryItem find(MemorySubject subject,String scopeType,String scopeId,String fact) {
        return items.selectOne(new LambdaQueryWrapper<MemoryItem>().eq(MemoryItem::getOwnerId,subject.ownerId())
                .eq(MemoryItem::getSubjectType,subject.subjectType()).eq(MemoryItem::getSubjectId,subject.subjectId())
                .eq(MemoryItem::getMemoryType,"FACT").eq(MemoryItem::getScopeType,scopeType)
                .apply("scope_id IS NOT DISTINCT FROM {0}",scopeId).eq(MemoryItem::getContent,fact)
                .eq(MemoryItem::getStatus,"ACTIVE").last("FOR UPDATE"));
    }
}
