package com.hethongdata.taichinh.service.source;

import com.hethongdata.taichinh.common.AppParams;
import com.hethongdata.taichinh.dto.source.DataSourceDtos.DataSourceRequest;
import com.hethongdata.taichinh.dto.source.DataSourceDtos.DataSourceResponse;
import com.hethongdata.taichinh.service.ingestion.DataSourcePersistenceService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class DataSourceService {
    private final DataSourcePersistenceService dataSources;

    public DataSourceService(DataSourcePersistenceService dataSources) {
        this.dataSources = dataSources;
    }

    @Transactional(readOnly = true)
    public List<DataSourceResponse> list() {
        return dataSources.findAllEntities().stream().map(DataSourceResponse::from).toList();
    }

    @Transactional
    public DataSourceResponse upsert(DataSourceRequest request) {
        String code = AppParams.requiredUpper(request.code(), "code");
        String sourceType = AppParams.requiredUpper(request.sourceType(), "sourceType");
        String licenseStatus =
                request.licenseStatus() == null
                        ? "UNKNOWN"
                        : AppParams.requiredUpper(request.licenseStatus(), "licenseStatus");
        if (!AppParams.DATA_SOURCE_TYPES.contains(sourceType))
            throw new IllegalArgumentException("Unsupported sourceType: " + sourceType);
        if (!AppParams.LICENSE_STATUSES.contains(licenseStatus))
            throw new IllegalArgumentException("Unsupported licenseStatus: " + licenseStatus);
        return DataSourceResponse.from(
                dataSources.upsert(
                        code,
                        AppParams.requiredTrimmed(request.name(), "name"),
                        sourceType,
                        request.baseUrl(),
                        request.provider(),
                        request.official(),
                        licenseStatus,
                        request.active()));
    }
}
