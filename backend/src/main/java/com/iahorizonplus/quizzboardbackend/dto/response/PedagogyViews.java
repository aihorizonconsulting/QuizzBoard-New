package com.iahorizonplus.quizzboardbackend.dto.response;

import java.util.List;

/** Réponses de la gestion pédagogique : Promotion → Classe → UE → Matières. */
public final class PedagogyViews {

    private PedagogyViews() {
    }

    /**
     * Enseignant affecté à une matière. registered = un compte formateur existe pour cet email (sinon
     * l'invitation est en attente d'inscription). L'email complet n'est montré qu'au propriétaire.
     */
    public record Teacher(String userId, String name, String email, String avatarUrl, boolean registered) {}

    public record SubjectItem(String id, String unitId, String classId, String title, Double coefficient,
                              Integer hours, Integer position, List<Teacher> teachers,
                              int quizzesCount, int coursesCount, boolean mine,
                              List<String> quizIds, boolean defaultSubject) {}

    public record UnitItem(String id, String classId, String code, String title, Integer credits,
                           Double coefficient, Integer position, List<SubjectItem> subjects, int hours) {}

    public record Totals(int units, int subjects, int credits, int hours) {}

    /** Programme d'une classe. canManage = propriétaire de la classe (ou administrateur). */
    public record ClassProgram(String classId, String className, String classCode, String promotionId,
                               String promotionLabel, String ownerName, boolean canManage,
                               List<UnitItem> units, Totals totals) {}

    /** Matière affectée à l'enseignant connecté (espace « Mes matières »). */
    public record MySubject(String id, String title, Double coefficient, Integer hours,
                            String unitCode, String unitTitle, String classId, String className, String classCode,
                            String classColor, String promotionLabel, String ownerName, int studentsCount,
                            int quizzesCount, int coursesCount) {}

    /** Compte formateur proposé par la recherche (email masqué). */
    public record TeacherCandidate(String userId, String name, String maskedEmail, String avatarUrl) {}

    public record QuizItem(String id, String title, String category, int questionsCount, String creatorName,
                           boolean mine, int participationsCount, double averageScorePercent) {}

    public record CourseItem(String id, String title, String category, String coverImage, int chaptersCount,
                             String creatorName, boolean mine) {}

    public record StudentResult(String id, String prenom, String nom, String email, String avatarUrl,
                                int quizzesCompletedCount, int quizzesCount, double averageScorePercent) {}

    /**
     * Détail d'une matière pour son enseignant ou pour le propriétaire de la classe : contenus rattachés
     * (quiz, cours) et résultats des élèves de la classe sur les quiz de la matière.
     */
    public record SubjectDetail(SubjectItem subject, String unitCode, String unitTitle,
                                String classId, String className, String classCode, String promotionLabel,
                                String ownerName, boolean canManage, boolean canLaunchLive,
                                List<QuizItem> quizzes, List<CourseItem> courses, List<StudentResult> students) {}
}
