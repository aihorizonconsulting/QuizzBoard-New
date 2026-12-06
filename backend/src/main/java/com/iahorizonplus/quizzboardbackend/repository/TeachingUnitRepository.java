package com.iahorizonplus.quizzboardbackend.repository;

import com.iahorizonplus.quizzboardbackend.entity.TeachingUnit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface TeachingUnitRepository extends JpaRepository<TeachingUnit, String> {
    List<TeachingUnit> findByClassIdOrderByPositionAscCreatedAtAsc(String classId);
    List<TeachingUnit> findByClassIdIn(Collection<String> classIds);
    long countByClassId(String classId);
    boolean existsByClassIdAndCodeIgnoreCase(String classId, String code);
    boolean existsByClassIdAndCodeIgnoreCaseAndIdNot(String classId, String code, String id);
    void deleteByClassId(String classId);
}
