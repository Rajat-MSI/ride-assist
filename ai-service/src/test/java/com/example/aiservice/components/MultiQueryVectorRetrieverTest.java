package com.example.aiservice.components;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.document.Document;
import org.springframework.ai.rag.Query;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.VectorStore;
import org.springframework.ai.vectorstore.filter.Filter;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MultiQueryVectorRetrieverTest
{
    @Mock
    private VectorStore vectorStore;

    @Test
    void parseSubQueriesStripsListMarkersPreservesNumericTermsAndCapsAtSix()
    {
        List<String> parsed = MultiQueryVectorRetriever.parseSubQueries("""
                1. royal enfield guerrilla 450 front tyre tire pressure psi
                - royal enfield guerrilla 450 engine oil capacity litres
                * 32 psi rear tyre pressure
                1. royal enfield guerrilla 450 front tyre tire pressure psi
                • royal enfield guerrilla 450 coolant type specification
                5. royal enfield guerrilla 450 spark plug gap mm
                6. royal enfield guerrilla 450 drive chain slack mm
                7. royal enfield guerrilla 450 extra topic exceeding limit
                """);

        assertEquals(List.of(
                "royal enfield guerrilla 450 front tyre tire pressure psi",
                "royal enfield guerrilla 450 engine oil capacity litres",
                "32 psi rear tyre pressure",
                "royal enfield guerrilla 450 coolant type specification",
                "royal enfield guerrilla 450 spark plug gap mm",
                "royal enfield guerrilla 450 drive chain slack mm"
        ), parsed);
    }

    @Test
    void retrieveSingleQueryUsesMaxTotalDocumentsAndPropagatesFilter()
    {
        Filter.Expression filter = new FilterExpressionBuilder().eq("brand", "royal enfield").build();
        Document doc = Document.builder().id("doc-1").text("Front 32 psi").score(0.91).build();
        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(doc));

        MultiQueryVectorRetriever retriever = new MultiQueryVectorRetriever(vectorStore, filter, 0.58, 4, 8);
        List<Document> results = retriever.retrieve(new Query("royal enfield guerrilla 450 tyre pressure"));

        assertEquals(1, results.size());
        assertEquals("doc-1", results.getFirst().getId());

        ArgumentCaptor<SearchRequest> captor = ArgumentCaptor.forClass(SearchRequest.class);
        verify(vectorStore).similaritySearch(captor.capture());
        assertEquals(8, captor.getValue().getTopK());
        assertEquals(0.58, captor.getValue().getSimilarityThreshold());
        assertEquals(filter, captor.getValue().getFilterExpression());
    }

    @Test
    void retrieveSkipsVectorStoreWhenSkipRagFlagOrNoRagMarkerPresent()
    {
        MultiQueryVectorRetriever retriever = new MultiQueryVectorRetriever(vectorStore, null, 0.58, 4, 8);

        Query flaggedQuery = Query.builder()
                .text("NO_RAG")
                .context(Map.of(BikeQueryRewriteTransformer.SKIP_RAG_KEY, Boolean.TRUE))
                .build();
        assertTrue(retriever.retrieve(flaggedQuery).isEmpty());
        assertTrue(retriever.retrieve(new Query("NO_RAG")).isEmpty());

        verify(vectorStore, never()).similaritySearch(any(SearchRequest.class));
    }

    @Test
    void retrieveFiltersShortBoilerplateChunksWhenSubstantiveChunksExist()
    {
        Document notesPage = Document.builder()
                .id("notes-158")
                .text("Royal Enfield Guerrilla 450156\nNOTES")
                .metadata(Map.of("source", "guerrilla.pdf", "page-number", 158))
                .score(0.90)
                .build();
        Document specPage = Document.builder()
                .id("spec-100")
                .text("TYRE PRESSURE: Front Solo 32 psi, Rear Solo 36 psi, Front With Pillion 32 psi, Rear With Pillion 36 psi.")
                .metadata(Map.of("source", "guerrilla.pdf", "page-number", 100))
                .score(0.89)
                .build();

        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenReturn(List.of(notesPage, specPage));

        MultiQueryVectorRetriever retriever = new MultiQueryVectorRetriever(vectorStore, null, 0.58, 4, 8);
        List<Document> results = retriever.retrieve(new Query("royal enfield guerrilla 450 tyre pressure"));

        assertEquals(1, results.size());
        assertEquals("spec-100", results.getFirst().getId());
        assertFalse(results.stream().anyMatch(d -> "notes-158".equals(d.getId())));
    }

    @Test
    void retrieveMultiQueryMergesRoundRobinDeduplicatesAndKeepsHigherScore()
    {
        Document sharedLow = Document.builder()
                .id("shared-page-18")
                .text("Tyre pressure Front 32 psi")
                .metadata(Map.of("source", "guerrilla.pdf", "page-number", 18))
                .score(0.82)
                .build();
        Document sharedHigh = Document.builder()
                .id("shared-page-18")
                .text("Tyre pressure Front 32 psi")
                .metadata(Map.of("source", "guerrilla.pdf", "page-number", 18))
                .score(0.95)
                .build();
        Document oilDoc = Document.builder()
                .id("oil-page-21")
                .text("Engine oil 1st dry fill 2.4 L, refill 2.1 L")
                .metadata(Map.of("source", "guerrilla.pdf", "page-number", 21))
                .score(0.89)
                .build();
        Document tireDoc2 = Document.builder()
                .id("tire-page-100")
                .text("Tyre pressure table page 100")
                .metadata(Map.of("source", "guerrilla.pdf", "page-number", 100))
                .score(0.88)
                .build();

        when(vectorStore.similaritySearch(any(SearchRequest.class))).thenAnswer(invocation -> {
            SearchRequest req = invocation.getArgument(0);
            if (req.getQuery().contains("tyre"))
            {
                return List.of(sharedLow, tireDoc2);
            }
            return List.of(oilDoc, sharedHigh);
        });

        MultiQueryVectorRetriever retriever = new MultiQueryVectorRetriever(vectorStore, null, 0.58, 4, 8);
        List<Document> results = retriever.retrieve(new Query(
                "royal enfield guerrilla 450 front tyre pressure\nroyal enfield guerrilla 450 engine oil capacity"));

        verify(vectorStore, times(2)).similaritySearch(any(SearchRequest.class));
        assertEquals(3, results.size());
        assertTrue(results.stream().anyMatch(d -> "oil-page-21".equals(d.getId())));
        assertTrue(results.stream().anyMatch(d -> "tire-page-100".equals(d.getId())));
        Document mergedShared = results.stream()
                .filter(d -> "shared-page-18".equals(d.getId()))
                .findFirst()
                .orElseThrow();
        assertEquals(0.95, mergedShared.getScore());
    }
}
