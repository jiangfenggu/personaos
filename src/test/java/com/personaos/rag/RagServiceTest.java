package com.personaos.rag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.personaos.context.ContextBlock;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class RagServiceTest {

  private final EmbeddingService embeddingService = mock(EmbeddingService.class);
  private final RagDocumentMapper mapper = mock(RagDocumentMapper.class);
  private final RagService service =
      new RagService(
          embeddingService,
          mapper,
          new com.personaos.owner.OwnerIdentityService(
              new com.personaos.config.PersonaProperties()));

  @Test
  void ingestEmbedsAndInsertsVectorLiteral() {
    when(embeddingService.embed("doc")).thenReturn(new float[] {0.1f, 0.2f});

    service.ingest("doc", "NOTE", "n1");

    ArgumentCaptor<RagDocument> captor = ArgumentCaptor.forClass(RagDocument.class);
    verify(mapper).insertDocument(captor.capture());
    RagDocument document = captor.getValue();
    assertEquals("doc", document.getContent());
    assertEquals("NOTE", document.getSourceType());
    assertTrue(document.getEmbedding().startsWith("["));
    assertTrue(document.getEmbedding().contains("0.1"));
  }

  @Test
  void searchEmbedsQueryAndQueriesMapper() {
    when(embeddingService.embed("q")).thenReturn(new float[] {0.5f});
    when(mapper.search(any(), eq(5))).thenReturn(List.of());

    service.search("q", 5);

    verify(mapper).search(any(), eq(5));
  }

  @Test
  void searchClampsTopK() {
    when(embeddingService.embed(any())).thenReturn(new float[] {0.5f});
    when(mapper.search(any(), eq(50))).thenReturn(List.of());

    service.search("q", 1000);

    verify(mapper).search(any(), eq(50));
  }

  @Test
  void vectorLiteralFormat() {
    assertEquals("[0.1,0.2,0.3]", RagService.toVectorLiteral(new float[] {0.1f, 0.2f, 0.3f}));
  }

  @Test
  void searchAsContextBlocksConvertsResults() {
    when(embeddingService.embed("q")).thenReturn(new float[] {0.5f});
    RagSearchResult r1 = new RagSearchResult();
    r1.setContent("片段一");
    r1.setSourceType("NOTE");
    RagSearchResult r2 = new RagSearchResult();
    r2.setContent("片段二");
    when(mapper.search(any(), eq(3))).thenReturn(List.of(r1, r2));

    List<ContextBlock> blocks = service.searchAsContextBlocks("q", 3);

    assertEquals(2, blocks.size());
    assertEquals("rag_retrieval", blocks.get(0).type());
    assertTrue(blocks.get(0).content().contains("片段一"));
  }

  @Test
  void searchAsContextBlocksFailsOpenOnError() {
    when(embeddingService.embed(any())).thenThrow(new RuntimeException("embed down"));

    List<ContextBlock> blocks = service.searchAsContextBlocks("q", 3);

    assertTrue(blocks.isEmpty());
  }
}
