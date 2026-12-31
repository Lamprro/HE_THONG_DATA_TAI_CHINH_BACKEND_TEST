package com.hethongdata.taichinh.service.ingestion;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hethongdata.taichinh.application.port.ExternalFinancialDataPort;
import com.hethongdata.taichinh.application.port.model.ExternalOperation;
import com.hethongdata.taichinh.dto.ingestion.IngestionDtos.ManualIngestionRequest;
import com.hethongdata.taichinh.entity.ingestion.DataSourceEntity;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class ManualIngestionSourceSelectionTests {
    final ExternalFinancialDataPort port = mock(ExternalFinancialDataPort.class);
    final DataSourcePersistenceService sources = mock(DataSourcePersistenceService.class);
    final IngestionRunPersistenceService runs = mock(IngestionRunPersistenceService.class);
    final com.hethongdata.taichinh.repository.jpa.master.SecurityJpaRepository securities =
            mock(com.hethongdata.taichinh.repository.jpa.master.SecurityJpaRepository.class);
    final IngestionService service = new IngestionService(port, sources, runs,
            mock(com.hethongdata.taichinh.repository.jpa.ingestion.RawPayloadJpaRepository.class), mock(IngestionCompletionService.class),
            new ChecksumService(), new ObjectMapper(), securities);

    @org.junit.jupiter.api.BeforeEach void listing() {
        when(securities.findListing("FPT", null)).thenReturn(Optional.of(mock(com.hethongdata.taichinh.entity.master.SecurityEntity.class)));
    }

    ManualIngestionRequest request(String code) {
        var request = new ManualIngestionRequest(ExternalOperation.QUOTE, "vnstock", code, "FPT", null, null, null, null, null);
        return request;
    }

    @Test void librarySourceIsRejectedBeforeNetworkOrPersistence() {
        when(sources.findEntityActiveByCode("VNSTOCK_LIBRARY")).thenReturn(Optional.of(
                DataSourceEntity.create("VNSTOCK_LIBRARY", "Library", "LIBRARY", null, "vnstock", false, "UNKNOWN")));
        assertThatThrownBy(() -> service.ingest(request("VNSTOCK_LIBRARY")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("requires an API data source");
        verifyNoInteractions(port, runs);
    }

    @Test void explicitSourceCodeDoesNotFallBackToProviderLookup() {
        when(sources.findEntityActiveByCode("VNSTOCK_API")).thenReturn(Optional.of(
                DataSourceEntity.create("VNSTOCK_API", "API", "API", null, "vnstock", false, "UNKNOWN")));
        // Stop at the network boundary: this test verifies routing, not a provider response.
        var boundary = new IllegalStateException("TEST_NETWORK_BOUNDARY");
        when(port.resolveUri(any())).thenThrow(boundary);
        assertThatThrownBy(() -> service.ingest(request(" VNSTOCK_API "))).isSameAs(boundary);
        verify(sources).findEntityActiveByCode("VNSTOCK_API");
        verify(sources, never()).findEntityActiveByProvider(any());
        verifyNoInteractions(runs);
    }

    @Test void unavailableExplicitSourceIsNotSilentlySubstituted() {
        when(sources.findEntityActiveByCode("MISSING")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.ingest(request("MISSING")))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("No active data source");
        verify(sources, never()).findEntityActiveByProvider(any());
        verifyNoInteractions(port, runs);
    }
}
