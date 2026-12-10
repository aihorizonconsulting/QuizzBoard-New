package com.iahorizonplus.quizzboardbackend.repository;

import com.iahorizonplus.quizzboardbackend.entity.Subject;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

@Repository
public interface SubjectRepository extends JpaRepository<Subject, String> {
    List<Subject> findByClassIdOrderByPositionAscCreatedAtAsc(String classId);
    List<Subject> findByUnitIdOrderByPositionAscCreatedAtAsc(String unitId);
    List<Subject> findByClassIdIn(Collection<String> classIds);
    long countByUnitId(String unitId);

    /** Matières affectées à cet enseignant (email en minuscules). */
    @Query("select s from Subject s where :email member of s.teacherEmails order by s.createdAt asc")
    List<Subject> findByTeacherEmail(@Param("email") String email);

    /** Matières (toutes classes) auxquelles ce quiz est rattaché. */
    @Query("select s from Subject s where :quizId member of s.quizIds")
    List<Subject> findByQuizId(@Param("quizId") String quizId);

    @Query("select count(s) > 0 from Subject s where s.classId = :classId and :email member of s.teacherEmails")
    boolean existsByClassIdAndTeacherEmail(@Param("classId") String classId, @Param("email") String email);
}
