package com.hethongdata.taichinh.service.macro;

import com.hethongdata.taichinh.repository.jpa.macro.MacroSeriesJpaRepository;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
public class MacroCoverageService {
  private final MacroSeriesJpaRepository repository;

  public MacroCoverageService(MacroSeriesJpaRepository repository) {
    this.repository = repository;
  }

  public List<Map<String, Object>> coverage() {
    return repository.vietnamCoverage();
  }
}
