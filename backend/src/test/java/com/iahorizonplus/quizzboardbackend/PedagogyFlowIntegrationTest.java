package com.iahorizonplus.quizzboardbackend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iahorizonplus.quizzboardbackend.entity.SubscriptionTier;
import com.iahorizonplus.quizzboardbackend.entity.User;
import com.iahorizonplus.quizzboardbackend.entity.UserRole;
import com.iahorizonplus.quizzboardbackend.external.SmtpEmailService;
import com.iahorizonplus.quizzboardbackend.repository.NotificationRepository;
import com.iahorizonplus.quizzboardbackend.repository.SubjectRepository;
import com.iahorizonplus.quizzboardbackend.repository.TeachingUnitRepository;
import com.iahorizonplus.quizzboardbackend.repository.UserRepository;
import com.iahorizonplus.quizzboardbackend.security.JwtUtils;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Gestion pédagogique (parcours HTTP -> base H2) : UE et matières d'une classe, affectation des matières à
 * d'autres enseignants, et droits de chaque profil (propriétaire, enseignant affecté, enseignant
 * désaffecté, apprenant).
 */
@SpringBootTest
@AutoConfigureMockMvc
class PedagogyFlowIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserRepository userRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private SubjectRepository subjectRepository;
    @Autowired private TeachingUnitRepository unitRepository;
    @Autowired private JwtUtils jwtUtils;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockitoBean private SmtpEmailService emailService;

    private User newUser(UserRole role, String prenom, String nom) {
        return userRepository.save(User.builder()
                .prenom(prenom).nom(nom).email(prenom.toLowerCase() + "." + UUID.randomUUID().toString().substring(0, 8) + "@test.local")
                .password(passwordEncoder.encode("Test1234!"))
                .role(role).subscriptionTier(SubscriptionTier.FREE).status("ACTIVE").build());
    }

    private ResultActions as(MockHttpServletRequestBuilder request, User user) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + jwtUtils.generateToken(user.getEmail(), user.getRole().name())));
    }

    private ResultActions withBody(MockHttpServletRequestBuilder request, Object body, User user) throws Exception {
        return as(request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)), user);
    }

    private JsonNode data(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString()).at("/data");
    }

    private String message(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString()).at("/message").asText();
    }

    private String createClass(User owner, String code) throws Exception {
        return data(withBody(post("/classes"), Map.of("name", "Licence 3 Génie Logiciel", "code", code, "level", "Licence 3"), owner)
                .andExpect(status().isCreated())).at("/id").asText();
    }

    private String createQuiz(User creator, String title) throws Exception {
        Map<String, Object> question = Map.of("id", "q-1", "text", "2 + 2 ?", "type", "SINGLE_CHOICE",
                "timeLimitSeconds", 30, "points", 100, "order", 1,
                "choices", List.of(Map.of("id", "c1", "text", "4", "isCorrect", true, "order", 1),
                        Map.of("id", "c2", "text", "5", "isCorrect", false, "order", 2)));
        Map<String, Object> payload = Map.of("title", title, "category", "Maths", "difficulty", "MEDIUM",
                "status", "PUBLISHED", "visibility", "PRIVATE", "questionsCount", 1, "questions", List.of(question),
                "createdAt", LocalDate.now().toString());
        return data(withBody(post("/quizzes"), payload, creator).andExpect(status().isCreated())).at("/id").asText();
    }

    private String createCourse(User creator, String title) throws Exception {
        return data(withBody(post("/courses"), Map.of("title", title, "description", "Introduction", "category", "Maths",
                "status", "PUBLISHED"), creator).andExpect(status().isCreated())).at("/id").asText();
    }

    private String unitId(JsonNode program, int index) {
        return program.at("/units/" + index + "/id").asText();
    }

    @Test
    void ownerBuildsProgram_UnitsSubjectsTotalsOrderAndValidation() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Moussa", "Ndiaye");
        User otherCreator = newUser(UserRole.CREATOR, "Ibrahima", "Fall");
        String classId = createClass(owner, "GL3-" + UUID.randomUUID().toString().substring(0, 5));

        JsonNode program = data(as(get("/classes/" + classId + "/program"), owner).andExpect(status().isOk()));
        assertThat(program.at("/canManage").asBoolean()).isTrue();
        assertThat(program.at("/units").size()).isZero();

        data(withBody(post("/classes/" + classId + "/units"), Map.of("code", "ue1", "title", "Informatique fondamentale",
                "credits", 6, "coefficient", 2), owner).andExpect(status().isCreated()));
        program = data(withBody(post("/classes/" + classId + "/units"), Map.of("code", "UE2", "title", "Mathématiques",
                "credits", 4), owner).andExpect(status().isCreated()));
        assertThat(program.at("/units/0/code").asText()).isEqualTo("UE1");
        assertThat(program.at("/units/1/coefficient").asDouble()).isEqualTo(1.0);

        String ue1 = unitId(program, 0);
        String ue2 = unitId(program, 1);
        withBody(post("/units/" + ue1 + "/subjects"), Map.of("title", "Algorithmique", "coefficient", 3, "hours", 40), owner)
                .andExpect(status().isCreated());
        withBody(post("/units/" + ue1 + "/subjects"), Map.of("title", "Bases de données", "hours", 30), owner)
                .andExpect(status().isCreated());
        program = data(withBody(post("/units/" + ue2 + "/subjects"), Map.of("title", "Analyse", "hours", 20), owner)
                .andExpect(status().isCreated()));

        assertThat(program.at("/totals/units").asInt()).isEqualTo(2);
        assertThat(program.at("/totals/subjects").asInt()).isEqualTo(3);
        assertThat(program.at("/totals/credits").asInt()).isEqualTo(10);
        assertThat(program.at("/totals/hours").asInt()).isEqualTo(90);
        assertThat(program.at("/units/0/hours").asInt()).isEqualTo(70);

        // Réordonner les UE et les matières
        program = data(withBody(put("/classes/" + classId + "/units/order"), Map.of("ids", List.of(ue2, ue1)), owner).andExpect(status().isOk()));
        assertThat(program.at("/units/0/title").asText()).isEqualTo("Mathématiques");
        String algo = program.at("/units/1/subjects/0/id").asText();
        String bdd = program.at("/units/1/subjects/1/id").asText();
        program = data(withBody(put("/units/" + ue1 + "/subjects/order"), Map.of("ids", List.of(bdd, algo)), owner).andExpect(status().isOk()));
        assertThat(program.at("/units/1/subjects/0/title").asText()).isEqualTo("Bases de données");
        withBody(put("/units/" + ue1 + "/subjects/order"), Map.of("ids", List.of(bdd)), owner).andExpect(status().isBadRequest());

        // Modifier, déplacer, valider
        program = data(withBody(put("/subjects/" + algo), Map.of("title", "Algorithmique avancée", "unitId", ue2), owner).andExpect(status().isOk()));
        assertThat(program.at("/units/0/subjects/1/title").asText()).isEqualTo("Algorithmique avancée");
        assertThat(program.at("/units/0/subjects/1/hours").asInt()).isEqualTo(40);
        assertThat(message(withBody(post("/classes/" + classId + "/units"), Map.of("title", " "), owner).andExpect(status().isBadRequest())))
                .contains("intitulé");
        assertThat(message(withBody(post("/classes/" + classId + "/units"), Map.of("code", "UE1", "title", "Doublon"), owner).andExpect(status().isBadRequest())))
                .contains("déjà utilisé");
        withBody(put("/units/" + ue1), Map.of("credits", 99), owner).andExpect(status().isBadRequest());
        withBody(put("/subjects/" + bdd), Map.of("hours", -3), owner).andExpect(status().isBadRequest());

        // Un autre formateur ne voit ni ne modifie le programme
        as(get("/classes/" + classId + "/program"), otherCreator).andExpect(status().isForbidden());
        withBody(post("/classes/" + classId + "/units"), Map.of("title", "Intrusion"), otherCreator).andExpect(status().isForbidden());
        as(delete("/units/" + ue1), otherCreator).andExpect(status().isForbidden());

        // Supprimer une UE supprime ses matières
        program = data(as(delete("/units/" + ue1), owner).andExpect(status().isOk()));
        assertThat(program.at("/totals/units").asInt()).isEqualTo(1);
        assertThat(program.at("/totals/subjects").asInt()).isEqualTo(2);
        assertThat(program.at("/units/0/position").asInt()).isZero();

        // Supprimer la classe supprime son programme
        as(delete("/classes/" + classId), owner).andExpect(status().isOk());
        assertThat(unitRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId)).isEmpty();
        assertThat(subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId)).isEmpty();
    }

    @Test
    void assignedTeacher_ManagesHisSubject_ThenLosesAccessWhenUnassigned() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Moussa", "Ndiaye");
        User teacher = newUser(UserRole.CREATOR, "Aminata", "Diallo");
        User outsider = newUser(UserRole.CREATOR, "Cheikh", "Sy");
        User learner = newUser(UserRole.LEARNER, "Awa", "Ba");
        String code = "GL3-" + UUID.randomUUID().toString().substring(0, 5);
        String classId = createClass(owner, code);
        JsonNode program = data(withBody(post("/classes/" + classId + "/units"), Map.of("title", "Informatique"), owner).andExpect(status().isCreated()));
        program = data(withBody(post("/units/" + unitId(program, 0) + "/subjects"), Map.of("title", "Algorithmique", "hours", 40), owner).andExpect(status().isCreated()));
        String subjectId = program.at("/units/0/subjects/0/id").asText();
        withBody(post("/classes/join"), Map.of("code", code), learner).andExpect(status().isOk());

        // Recherche : 3 caractères minimum, email masqué
        assertThat(data(as(get("/teachers/search").param("q", "am"), owner)).size()).isZero();
        JsonNode found = data(as(get("/teachers/search").param("q", "aminata dia"), owner).andExpect(status().isOk()));
        assertThat(found.size()).isEqualTo(1);
        assertThat(found.at("/0/maskedEmail").asText()).startsWith("am•••@");
        assertThat(found.at("/0/maskedEmail").asText()).doesNotContain(teacher.getEmail());
        as(get("/teachers/search").param("q", "awa"), owner).andExpect(status().isOk());
        assertThat(data(as(get("/teachers/search").param("q", "awa b"), owner)).size()).isZero(); // apprenant exclu

        // Affectation : refus d'un compte apprenant, du propriétaire et des doublons
        assertThat(message(withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("email", learner.getEmail()), owner)
                .andExpect(status().isBadRequest()))).contains("compte apprenant");
        assertThat(message(withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("email", owner.getEmail()), owner)
                .andExpect(status().isBadRequest()))).contains("propriétaire");
        withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("email", "pas-un-email"), owner).andExpect(status().isBadRequest());
        program = data(withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("userId", found.at("/0/userId").asText()), owner)
                .andExpect(status().isOk()));
        assertThat(program.at("/units/0/subjects/0/teachers/0/email").asText()).isEqualTo(teacher.getEmail());
        assertThat(program.at("/units/0/subjects/0/teachers/0/registered").asBoolean()).isTrue();
        withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("email", teacher.getEmail().toUpperCase()), owner)
                .andExpect(status().isBadRequest());
        withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("email", outsider.getEmail()), teacher).andExpect(status().isForbidden());
        assertThat(notificationRepository.findByUserIdOrderByCreatedAtDesc(teacher.getId()))
                .anyMatch(n -> "CLASS".equals(n.getType()) && n.getTitle().contains("Algorithmique"));
        verify(emailService).sendTeachingAssignmentEmail(eq(teacher.getEmail()), any(), any(), eq("Algorithmique"), any(), eq(true), eq(true), contains("/app/matieres/" + subjectId));

        // L'enseignant affecté : « Mes matières », programme de la classe, détail de sa matière
        JsonNode mine = data(as(get("/subjects/mine"), teacher).andExpect(status().isOk()));
        assertThat(mine.size()).isEqualTo(1);
        assertThat(mine.at("/0/className").asText()).isEqualTo("Licence 3 Génie Logiciel");
        assertThat(mine.at("/0/studentsCount").asInt()).isEqualTo(1);
        JsonNode teacherProgram = data(as(get("/classes/" + classId + "/program"), teacher).andExpect(status().isOk()));
        assertThat(teacherProgram.at("/canManage").asBoolean()).isFalse();
        assertThat(teacherProgram.at("/units/0/subjects/0/mine").asBoolean()).isTrue();
        withBody(post("/classes/" + classId + "/units"), Map.of("title", "Intrusion"), teacher).andExpect(status().isForbidden());
        withBody(put("/subjects/" + subjectId), Map.of("title", "Renommée"), teacher).andExpect(status().isForbidden());

        // Il rattache ses propres quiz et cours (pas ceux des autres) ; ils sont proposés à la classe
        String teacherQuiz = createQuiz(teacher, "Tri et complexité");
        String outsiderQuiz = createQuiz(outsider, "Quiz d'un autre formateur");
        String teacherCourse = createCourse(teacher, "Les algorithmes de tri");
        JsonNode detail = data(as(put("/subjects/" + subjectId + "/quizzes/" + teacherQuiz), teacher).andExpect(status().isOk()));
        assertThat(detail.at("/quizzes/0/title").asText()).isEqualTo("Tri et complexité");
        assertThat(detail.at("/quizzes/0/mine").asBoolean()).isTrue();
        as(put("/subjects/" + subjectId + "/quizzes/" + outsiderQuiz), teacher).andExpect(status().isForbidden());
        detail = data(as(put("/subjects/" + subjectId + "/courses/" + teacherCourse), teacher).andExpect(status().isOk()));
        assertThat(detail.at("/courses/0/title").asText()).isEqualTo("Les algorithmes de tri");
        assertThat(data(as(get("/classes/" + classId + "/quizzes"), learner)).findValuesAsText("id")).contains(teacherQuiz);
        assertThat(data(as(get("/courses/" + teacherCourse), learner)).at("/assignedClassIds").toString()).contains(classId);
        assertThat(data(as(get("/classes/" + classId + "/quizzes"), teacher).andExpect(status().isOk())).size()).isEqualTo(1);
        as(get("/classes/" + classId + "/quizzes"), outsider).andExpect(status().isForbidden());

        // Résultats des élèves sur les quiz de la matière
        JsonNode quiz = data(as(get("/quizzes/" + teacherQuiz), learner));
        String goodChoice = quiz.at("/questions/0/choices/0/isCorrect").asBoolean()
                ? quiz.at("/questions/0/choices/0/id").asText() : quiz.at("/questions/0/choices/1/id").asText();
        withBody(post("/participations"), Map.of("quizId", teacherQuiz, "participantName", "Awa Ba", "status", "COMPLETED",
                "timeTotalSeconds", 5, "answers", List.of(Map.of("questionId", quiz.at("/questions/0/id").asText(),
                        "selectedChoiceIds", List.of(goodChoice), "timeSpentSeconds", 5))), learner).andExpect(status().isCreated());
        detail = data(as(get("/subjects/" + subjectId), teacher).andExpect(status().isOk()));
        assertThat(detail.at("/students/0/email").asText()).isEqualTo(learner.getEmail());
        assertThat(detail.at("/students/0/quizzesCompletedCount").asInt()).isEqualTo(1);
        assertThat(detail.at("/students/0/averageScorePercent").asDouble()).isEqualTo(100.0);
        assertThat(detail.at("/canManage").asBoolean()).isFalse();
        assertThat(detail.at("/canLaunchLive").asBoolean()).isTrue();

        // Retirer le quiz de la matière le retire de la classe
        as(delete("/subjects/" + subjectId + "/quizzes/" + teacherQuiz), teacher).andExpect(status().isOk());
        assertThat(data(as(get("/classes/" + classId + "/quizzes"), learner)).size()).isZero();

        // Un formateur non affecté et un apprenant n'accèdent pas à la matière
        as(get("/subjects/" + subjectId), outsider).andExpect(status().isForbidden());
        as(get("/subjects/" + subjectId), learner).andExpect(status().isForbidden());
        as(get("/classes/" + classId + "/program"), learner).andExpect(status().isOk());

        // Désaffectation : perte d'accès immédiate, notification et email
        program = data(as(delete("/subjects/" + subjectId + "/teachers").param("email", teacher.getEmail()), owner).andExpect(status().isOk()));
        assertThat(program.at("/units/0/subjects/0/teachers").size()).isZero();
        as(get("/subjects/" + subjectId), teacher).andExpect(status().isForbidden());
        as(put("/subjects/" + subjectId + "/quizzes/" + teacherQuiz), teacher).andExpect(status().isForbidden());
        as(get("/classes/" + classId + "/program"), teacher).andExpect(status().isForbidden());
        assertThat(data(as(get("/subjects/mine"), teacher)).size()).isZero();
        assertThat(notificationRepository.findByUserIdOrderByCreatedAtDesc(teacher.getId()))
                .anyMatch(n -> n.getTitle().startsWith("Vous n'êtes plus affecté"));
        verify(emailService).sendTeachingAssignmentEmail(eq(teacher.getEmail()), any(), any(), eq("Algorithmique"), any(), eq(false), eq(true), any());
        as(delete("/subjects/" + subjectId + "/teachers").param("email", teacher.getEmail()), owner).andExpect(status().isNotFound());
    }

    @Test
    void invitedTeacherWithoutAccount_GetsSubjectOnceRegistered() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Moussa", "Ndiaye");
        String classId = createClass(owner, "M2-" + UUID.randomUUID().toString().substring(0, 5));
        JsonNode program = data(withBody(post("/classes/" + classId + "/units"), Map.of("title", "Data"), owner).andExpect(status().isCreated()));
        program = data(withBody(post("/units/" + unitId(program, 0) + "/subjects"), Map.of("title", "Statistiques"), owner).andExpect(status().isCreated()));
        String subjectId = program.at("/units/0/subjects/0/id").asText();

        String email = "nouveau.prof." + UUID.randomUUID().toString().substring(0, 6) + "@ecole.sn";
        program = data(withBody(post("/subjects/" + subjectId + "/teachers"), Map.of("email", " " + email.toUpperCase() + " "), owner)
                .andExpect(status().isOk()));
        assertThat(program.at("/units/0/subjects/0/teachers/0/registered").asBoolean()).isFalse();
        assertThat(program.at("/units/0/subjects/0/teachers/0/email").asText()).isEqualTo(email);
        verify(emailService).sendTeachingAssignmentEmail(eq(email), isNull(), any(), eq("Statistiques"), any(), eq(true), eq(false), contains("/inscription?email="));

        User registered = userRepository.save(User.builder().prenom("Nouveau").nom("Prof").email(email)
                .password(passwordEncoder.encode("Test1234!")).role(UserRole.CREATOR)
                .subscriptionTier(SubscriptionTier.FREE).status("ACTIVE").build());
        assertThat(data(as(get("/subjects/mine"), registered)).at("/0/title").asText()).isEqualTo("Statistiques");
        as(get("/subjects/" + subjectId), registered).andExpect(status().isOk());
    }

    @Test
    void archivedPromotion_ProgramIsReadOnly() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Moussa", "Ndiaye");
        String promotionId = data(withBody(post("/promotions"), Map.of("code", "P5", "name", "Promotion 5", "year", "2026 - 2027", "status", "IN_PROGRESS"), owner)
                .andExpect(status().isCreated())).at("/id").asText();
        String classId = data(withBody(post("/classes"), Map.of("name", "Licence 2", "code", "L2-" + UUID.randomUUID().toString().substring(0, 5),
                "promotionId", promotionId), owner).andExpect(status().isCreated())).at("/id").asText();
        JsonNode program = data(withBody(post("/classes/" + classId + "/units"), Map.of("title", "UE ouverte"), owner).andExpect(status().isCreated()));
        assertThat(program.at("/promotionLabel").asText()).isEqualTo("Promotion 5");

        withBody(put("/promotions/" + promotionId), Map.of("code", "P5", "name", "Promotion 5", "year", "2026 - 2027", "status", "ARCHIVED"), owner).andExpect(status().isOk());
        assertThat(message(withBody(post("/classes/" + classId + "/units"), Map.of("title", "UE tardive"), owner)
                .andExpect(status().isBadRequest()))).contains("archivée");
        as(get("/classes/" + classId + "/program"), owner).andExpect(status().isOk());
    }

    @Test
    void searchNeedsAccountAndUnknownIdsAreNotFound() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Moussa", "Ndiaye");
        mvc.perform(get("/teachers/search").param("q", "moussa")).andExpect(status().isUnauthorized());
        as(get("/subjects/inconnu"), owner).andExpect(status().isNotFound());
        withBody(post("/units/inconnu/subjects"), Map.of("title", "X"), owner).andExpect(status().isNotFound());
        User learner = newUser(UserRole.LEARNER, "Awa", "Ba");
        as(get("/teachers/search").param("q", "moussa"), learner).andExpect(status().isForbidden());
    }
}
