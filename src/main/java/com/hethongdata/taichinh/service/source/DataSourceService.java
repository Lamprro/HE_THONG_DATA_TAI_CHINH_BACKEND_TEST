package com.hethongdata.taichinh.service.source;

import com.hethongdata.taichinh.common.AppParams;
import com.hethongdata.taichinh.dto.source.DataSourceDtos.DataSourceRequest;
import com.hethongdata.taichinh.dto.source.DataSourceDtos.DataSourceResponse;
import com.hethongdata.taichinh.service.admin.AdminChangeLog;
import com.hethongdata.taichinh.service.ingestion.DataSourcePersistenceService;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class DataSourceService {
    private final DataSourcePersistenceService dataSources;
    private final AdminChangeLog changes;

    public DataSourceService(DataSourcePersistenceService dataSources, AdminChangeLog changes) {
        this.dataSources = dataSources;
        this.changes = changes;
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
        DataSourceResponse before =
                dataSources.findEntityByCode(code).map(DataSourceResponse::from).orElse(null);
        DataSourceResponse saved = DataSourceResponse.from(
                dataSources.upsert(
                        code,
                        AppParams.requiredTrimmed(request.name(), "name"),
                        sourceType,
                        request.baseUrl(),
                        request.provider(),
                        request.official(),
                        licenseStatus,
                        request.active()));
        changes.record("SOURCE_CONFIG", "data-source:" + code, "Data source configuration saved", before, saved);
        return saved;
    }
}
