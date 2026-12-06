package com.iahorizonplus.quizzboardbackend.controller;

import com.iahorizonplus.quizzboardbackend.dto.request.PedagogyRequests;
import com.iahorizonplus.quizzboardbackend.dto.response.ApiResponse;
import com.iahorizonplus.quizzboardbackend.dto.response.PedagogyViews.ClassProgram;
import com.iahorizonplus.quizzboardbackend.dto.response.PedagogyViews.MySubject;
import com.iahorizonplus.quizzboardbackend.dto.response.PedagogyViews.SubjectDetail;
import com.iahorizonplus.quizzboardbackend.dto.response.PedagogyViews.TeacherCandidate;
import com.iahorizonplus.quizzboardbackend.security.UserPrincipal;
import com.iahorizonplus.quizzboardbackend.service.impl.PedagogyService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Programme des classes (UE et matières) et affectation des matières aux enseignants. */
@RestController
@RequiredArgsConstructor
@Tag(name = "Gestion pédagogique", description = "Promotion → Classe → UE → Matières, affectation des enseignants")
public class PedagogyController {

    private final PedagogyService pedagogyService;

    // ------------------------------------------------------------------ Programme et UE

    @GetMapping("/classes/{classId}/program")
    @Operation(summary = "Programme d'une classe : UE, matières, enseignants et totaux")
    public ResponseEntity<ApiResponse<ClassProgram>> program(@PathVariable String classId,
                                                             @AuthenticationPrincipal UserPrincipal user,
                                                             HttpServletRequest request) {
        return ok(pedagogyService.program(classId, email(user)), "Programme de la classe récupéré.", request);
    }

    @PostMapping("/classes/{classId}/units")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Créer une UE dans une classe (propriétaire de la classe)")
    public ResponseEntity<ApiResponse<ClassProgram>> createUnit(@PathVariable String classId,
                                                                @RequestBody PedagogyRequests.UnitForm form,
                                                                @AuthenticationPrincipal UserPrincipal user,
                                                                HttpServletRequest request) {
        return created(pedagogyService.createUnit(classId, form, email(user)), "UE créée.", request);
    }

    @PutMapping("/classes/{classId}/units/order")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Réordonner les UE d'une classe")
    public ResponseEntity<ApiResponse<ClassProgram>> reorderUnits(@PathVariable String classId,
                                                                  @RequestBody PedagogyRequests.Order order,
                                                                  @AuthenticationPrincipal UserPrincipal user,
                                                                  HttpServletRequest request) {
        return ok(pedagogyService.reorderUnits(classId, order == null ? null : order.ids(), email(user)), "Ordre des UE enregistré.", request);
    }

    @PutMapping("/units/{unitId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Modifier une UE")
    public ResponseEntity<ApiResponse<ClassProgram>> updateUnit(@PathVariable String unitId,
                                                                @RequestBody PedagogyRequests.UnitForm form,
                                                                @AuthenticationPrincipal UserPrincipal user,
                                                                HttpServletRequest request) {
        return ok(pedagogyService.updateUnit(unitId, form, email(user)), "UE modifiée.", request);
    }

    @DeleteMapping("/units/{unitId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Supprimer une UE et ses matières")
    public ResponseEntity<ApiResponse<ClassProgram>> deleteUnit(@PathVariable String unitId,
                                                                @AuthenticationPrincipal UserPrincipal user,
                                                                HttpServletRequest request) {
        return ok(pedagogyService.deleteUnit(unitId, email(user)), "UE supprimée.", request);
    }

    // ------------------------------------------------------------------ Matières

    @PostMapping("/units/{unitId}/subjects")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Créer une matière dans une UE")
    public ResponseEntity<ApiResponse<ClassProgram>> createSubject(@PathVariable String unitId,
                                                                   @RequestBody PedagogyRequests.SubjectForm form,
                                                                   @AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return created(pedagogyService.createSubject(unitId, form, email(user)), "Matière créée.", request);
    }

    @PutMapping("/units/{unitId}/subjects/order")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Réordonner les matières d'une UE")
    public ResponseEntity<ApiResponse<ClassProgram>> reorderSubjects(@PathVariable String unitId,
                                                                     @RequestBody PedagogyRequests.Order order,
                                                                     @AuthenticationPrincipal UserPrincipal user,
                                                                     HttpServletRequest request) {
        return ok(pedagogyService.reorderSubjects(unitId, order == null ? null : order.ids(), email(user)), "Ordre des matières enregistré.", request);
    }

    @GetMapping("/subjects/mine")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Matières affectées à l'enseignant connecté")
    public ResponseEntity<ApiResponse<List<MySubject>>> mySubjects(@AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return ok(pedagogyService.mySubjects(email(user)), "Vos matières.", request);
    }

    @GetMapping("/subjects/{subjectId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Détail d'une matière : contenus et résultats des élèves (propriétaire ou enseignant affecté)")
    public ResponseEntity<ApiResponse<SubjectDetail>> subject(@PathVariable String subjectId,
                                                              @AuthenticationPrincipal UserPrincipal user,
                                                              HttpServletRequest request) {
        return ok(pedagogyService.subjectDetail(subjectId, email(user)), "Matière récupérée.", request);
    }

    @PutMapping("/subjects/{subjectId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Modifier une matière (ou la déplacer dans une autre UE)")
    public ResponseEntity<ApiResponse<ClassProgram>> updateSubject(@PathVariable String subjectId,
                                                                   @RequestBody PedagogyRequests.SubjectForm form,
                                                                   @AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return ok(pedagogyService.updateSubject(subjectId, form, email(user)), "Matière modifiée.", request);
    }

    @DeleteMapping("/subjects/{subjectId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Supprimer une matière")
    public ResponseEntity<ApiResponse<ClassProgram>> deleteSubject(@PathVariable String subjectId,
                                                                   @AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return ok(pedagogyService.deleteSubject(subjectId, email(user)), "Matière supprimée.", request);
    }

    // ------------------------------------------------------------------ Enseignants

    @GetMapping("/teachers/search")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Rechercher un compte formateur par nom ou email (3 caractères minimum)")
    public ResponseEntity<ApiResponse<List<TeacherCandidate>>> searchTeachers(@RequestParam(name = "q", required = false) String query,
                                                                              @AuthenticationPrincipal UserPrincipal user,
                                                                              HttpServletRequest request) {
        return ok(pedagogyService.searchTeachers(query, email(user)), "Résultats de la recherche.", request);
    }

    @PostMapping("/subjects/{subjectId}/teachers")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Affecter la matière à un enseignant (invitation par email s'il n'a pas de compte)")
    public ResponseEntity<ApiResponse<ClassProgram>> assignTeacher(@PathVariable String subjectId,
                                                                   @RequestBody PedagogyRequests.TeacherAssignment body,
                                                                   @AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return ok(pedagogyService.assignTeacher(subjectId, body, email(user)), "Enseignant affecté à la matière.", request);
    }

    @DeleteMapping("/subjects/{subjectId}/teachers")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Désaffecter un enseignant : il perd immédiatement l'accès à la matière")
    public ResponseEntity<ApiResponse<ClassProgram>> unassignTeacher(@PathVariable String subjectId,
                                                                     @RequestParam("email") String teacherEmail,
                                                                     @AuthenticationPrincipal UserPrincipal user,
                                                                     HttpServletRequest request) {
        return ok(pedagogyService.unassignTeacher(subjectId, teacherEmail, email(user)), "Enseignant désaffecté de la matière.", request);
    }

    // ------------------------------------------------------------------ Contenus d'une matière

    @PutMapping("/subjects/{subjectId}/quizzes/{quizId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Rattacher un quiz à la matière (il est aussi proposé à la classe)")
    public ResponseEntity<ApiResponse<SubjectDetail>> attachQuiz(@PathVariable String subjectId, @PathVariable String quizId,
                                                                 @AuthenticationPrincipal UserPrincipal user,
                                                                 HttpServletRequest request) {
        return ok(pedagogyService.attachQuiz(subjectId, quizId, email(user)), "Quiz rattaché à la matière.", request);
    }

    @DeleteMapping("/subjects/{subjectId}/quizzes/{quizId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Retirer un quiz de la matière")
    public ResponseEntity<ApiResponse<SubjectDetail>> detachQuiz(@PathVariable String subjectId, @PathVariable String quizId,
                                                                 @AuthenticationPrincipal UserPrincipal user,
                                                                 HttpServletRequest request) {
        return ok(pedagogyService.detachQuiz(subjectId, quizId, email(user)), "Quiz retiré de la matière.", request);
    }

    @PutMapping("/subjects/{subjectId}/courses/{courseId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Rattacher un cours à la matière (il est aussi proposé à la classe)")
    public ResponseEntity<ApiResponse<SubjectDetail>> attachCourse(@PathVariable String subjectId, @PathVariable String courseId,
                                                                   @AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return ok(pedagogyService.attachCourse(subjectId, courseId, email(user)), "Cours rattaché à la matière.", request);
    }

    @DeleteMapping("/subjects/{subjectId}/courses/{courseId}")
    @PreAuthorize("hasRole('CREATOR') or hasRole('ADMIN')")
    @Operation(summary = "Retirer un cours de la matière")
    public ResponseEntity<ApiResponse<SubjectDetail>> detachCourse(@PathVariable String subjectId, @PathVariable String courseId,
                                                                   @AuthenticationPrincipal UserPrincipal user,
                                                                   HttpServletRequest request) {
        return ok(pedagogyService.detachCourse(subjectId, courseId, email(user)), "Cours retiré de la matière.", request);
    }

    // ------------------------------------------------------------------

    private static String email(UserPrincipal user) {
        return user != null ? user.getEmail() : null;
    }

    private static <T> ResponseEntity<ApiResponse<T>> ok(T data, String message, HttpServletRequest request) {
        return ResponseEntity.ok(ApiResponse.ok(data, message, List.of(), request.getRequestURI()));
    }

    private static <T> ResponseEntity<ApiResponse<T>> created(T data, String message, HttpServletRequest request) {
        return new ResponseEntity<>(ApiResponse.created(data, message, List.of(), request.getRequestURI()), HttpStatus.CREATED);
    }
}
