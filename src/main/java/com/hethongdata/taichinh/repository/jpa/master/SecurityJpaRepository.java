package com.hethongdata.taichinh.repository.jpa.master;

import com.hethongdata.taichinh.entity.master.SecurityEntity;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface SecurityJpaRepository extends JpaRepository<SecurityEntity, UUID> {
    List<SecurityEntity> findAllBySymbolIgnoreCase(String symbol);

    default Optional<SecurityEntity> findBySymbolIgnoreCase(String symbol) {
        return findListing(symbol, null);
    }

    /** One ticker can be listed on several exchanges, so the exchange may only be left out when it is not. */
    default Optional<SecurityEntity> findListing(String symbol, String exchange) {
        var listings = findAllBySymbolIgnoreCase(symbol).stream()
                .filter(security -> exchange == null || exchange.isBlank()
                        || exchange.trim().equalsIgnoreCase(security.getExchange()))
                .toList();
        if (listings.size() > 1)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Security is ambiguous; specify exchange");
        return listings.stream().findFirst();
    }

    /** Index sources name members by ticker only; a ticker listed twice means the one on the index's exchange. */
    default Optional<SecurityEntity> findIndexMember(String symbol, String indexExchange) {
        return findAllBySymbolIgnoreCase(symbol).size() > 1 ? findListing(symbol, indexExchange) : findListing(symbol, null);
    }

    @Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select security from SecurityEntity security where security.id = :id")
    Optional<SecurityEntity> findByIdForUpdate(@Param("id") UUID id);

    List<SecurityEntity> findByIsActiveTrueOrderBySymbolAsc();
}
