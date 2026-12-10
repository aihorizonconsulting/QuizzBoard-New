package com.iahorizonplus.quizzboardbackend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iahorizonplus.quizzboardbackend.entity.Classe;
import com.iahorizonplus.quizzboardbackend.entity.Subject;
import com.iahorizonplus.quizzboardbackend.entity.SubscriptionTier;
import com.iahorizonplus.quizzboardbackend.entity.User;
import com.iahorizonplus.quizzboardbackend.entity.UserRole;
import com.iahorizonplus.quizzboardbackend.external.SmtpEmailService;
import com.iahorizonplus.quizzboardbackend.repository.ClasseRepository;
import com.iahorizonplus.quizzboardbackend.repository.SubjectRepository;
import com.iahorizonplus.quizzboardbackend.repository.UserRepository;
import com.iahorizonplus.quizzboardbackend.security.JwtUtils;
import com.iahorizonplus.quizzboardbackend.service.impl.PedagogyService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Corrections de la recette du 10/12 :
 * <ul>
 *   <li>un quiz assigné à une classe est toujours rattaché à une matière d'une UE (matière choisie ou matière
 *       par défaut), et les quiz déjà assignés sont rangés dans la matière par défaut de leur classe ;</li>
 *   <li>chaque profil ne peut payer que son forfait (STARTER pour un formateur, Apprenant Plus pour un apprenant) ;</li>
 *   <li>le bouton de l'email de résultats mène à l'espace du compte, ou à l'inscription sans compte.</li>
 * </ul>
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "app.payment.simulation-enabled=true",
        "app.payment.paydunya.master-key=",
        "app.payment.paydunya.private-key=",
        "app.payment.paydunya.token="
})
class RecetteFixesIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserRepository userRepository;
    @Autowired private ClasseRepository classeRepository;
    @Autowired private SubjectRepository subjectRepository;
    @Autowired private PedagogyService pedagogyService;
    @Autowired private SmtpEmailService emailService;
    @Autowired private TransactionTemplate transactions;
    @Autowired private JwtUtils jwtUtils;
    @Autowired private PasswordEncoder passwordEncoder;

    private User newUser(UserRole role, String prenom) {
        return userRepository.save(User.builder()
                .prenom(prenom).nom("Test").email(prenom.toLowerCase() + "." + UUID.randomUUID().toString().substring(0, 8) + "@test.local")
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

    private String createClass(User owner) throws Exception {
        return data(withBody(post("/classes"), Map.of("name", "Master 1 Réseaux", "code", "M1R-" + UUID.randomUUID().toString().substring(0, 5),
                "level", "Master 1"), owner).andExpect(status().isCreated())).at("/id").asText();
    }

    private String createQuiz(User creator, String title) throws Exception {
        Map<String, Object> question = Map.of("id", "q-1", "text", "2 + 2 ?", "type", "SINGLE_CHOICE",
                "timeLimitSeconds", 30, "points", 100, "order", 1,
                "choices", List.of(Map.of("id", "c1", "text", "4", "isCorrect", true, "order", 1),
                        Map.of("id", "c2", "text", "5", "isCorrect", false, "order", 2)));
        Map<String, Object> payload = Map.of("title", title, "category", "Réseaux", "difficulty", "MEDIUM",
                "status", "PUBLISHED", "visibility", "PRIVATE", "questionsCount", 1, "questions", List.of(question),
                "createdAt", LocalDate.now().toString());
        return data(withBody(post("/quizzes"), payload, creator).andExpect(status().isCreated())).at("/id").asText();
    }

    private JsonNode program(String classId, User user) throws Exception {
        return data(as(get("/classes/" + classId + "/program"), user).andExpect(status().isOk()));
    }

    private List<String> assignedQuizIds(String classId) {
        return transactions.execute(tx -> new ArrayList<>(classeRepository.findById(classId).orElseThrow().getAssignedQuizIds()));
    }

    // ------------------------------------------------------------------ Quiz des classes ⇒ matière d'une UE

    @Test
    void quizAssignedToClass_GoesToChosenSubjectOrDefaultSubject_AndLeavesItWhenUnassigned() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Aminata");
        String classId = createClass(owner);
        String quizA = createQuiz(owner, "Adressage IP");
        String quizB = createQuiz(owner, "Routage");

        // Sans matière dans la classe : l'UE par défaut et sa matière sont créées
        as(put("/classes/" + classId + "/quizzes/" + quizA), owner).andExpect(status().isOk());
        JsonNode program = program(classId, owner);
        assertThat(program.at("/units").size()).isEqualTo(1);
        assertThat(program.at("/units/0/title").asText()).isEqualTo("UE par défaut");
        assertThat(program.at("/units/0/subjects/0/title").asText()).isEqualTo("Matière par défaut");
        assertThat(program.at("/units/0/subjects/0/defaultSubject").asBoolean()).isTrue();
        assertThat(program.at("/units/0/subjects/0/quizIds/0").asText()).isEqualTo(quizA);

        // Matière choisie
        program = data(withBody(post("/classes/" + classId + "/units"), Map.of("code", "UE1", "title", "Réseaux"), owner)
                .andExpect(status().isCreated()));
        String unitId = program.at("/units/1/id").asText();
        program = data(withBody(post("/units/" + unitId + "/subjects"), Map.of("title", "Routage IP"), owner)
                .andExpect(status().isCreated()));
        String subjectId = program.at("/units/1/subjects/0/id").asText();
        as(put("/classes/" + classId + "/quizzes/" + quizB).param("subjectId", subjectId), owner).andExpect(status().isOk());
        program = program(classId, owner);
        assertThat(program.at("/units/1/subjects/0/quizIds/0").asText()).isEqualTo(quizB);
        assertThat(program.at("/units/0/subjects/0/quizIds").size()).isEqualTo(1);

        // Une matière d'une autre classe est refusée, sans assigner le quiz
        String otherClassId = createClass(owner);
        String quizC = createQuiz(owner, "VLAN");
        ResultActions refused = as(put("/classes/" + otherClassId + "/quizzes/" + quizC).param("subjectId", subjectId), owner)
                .andExpect(status().isBadRequest());
        assertThat(message(refused)).contains("matière de cette classe");
        assertThat(assignedQuizIds(otherClassId)).doesNotContain(quizC);

        // Retirer le quiz de la classe le retire de sa matière
        as(delete("/classes/" + classId + "/quizzes/" + quizB), owner).andExpect(status().isOk());
        program = program(classId, owner);
        assertThat(program.at("/units/1/subjects/0/quizzesCount").asInt()).isZero();

        // Supprimer une matière retire de la classe les quiz qu'elle seule contenait
        String defaultSubjectId = program.at("/units/0/subjects/0/id").asText();
        as(delete("/subjects/" + defaultSubjectId), owner).andExpect(status().isOk());
        assertThat(assignedQuizIds(classId)).doesNotContain(quizA);
    }

    @Test
    void quizEditorClassAssignment_AndQuizDeletion_KeepSubjectsConsistent() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Cheikh");
        String classId = createClass(owner);
        String quizId = createQuiz(owner, "Sécurité réseau");

        // Assignation depuis le quiz (liste des classes) : matière par défaut
        withBody(put("/quizzes/" + quizId + "/assign-classes"), List.of(classId), owner).andExpect(status().isOk());
        JsonNode program = program(classId, owner);
        assertThat(program.at("/units/0/subjects/0/quizIds/0").asText()).isEqualTo(quizId);

        as(delete("/quizzes/" + quizId), owner).andExpect(status().is2xxSuccessful());
        assertThat(subjectRepository.findByQuizId(quizId)).isEmpty();
    }

    @Test
    void existingClassQuizzes_ArePlacedInDefaultSubject_Once() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Rokhaya");
        String classId = createClass(owner);
        String quizId = createQuiz(owner, "Quiz assigné avant les UE");
        // Assignation « ancienne » : directement dans la classe, sans matière
        transactions.executeWithoutResult(tx -> {
            Classe classe = classeRepository.findById(classId).orElseThrow();
            classe.getAssignedQuizIds().add(quizId);
            classeRepository.save(classe);
        });

        assertThat(pedagogyService.placeUnlinkedClassQuizzes()).isGreaterThanOrEqualTo(1);
        List<Subject> subjects = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId);
        assertThat(subjects).hasSize(1);
        assertThat(subjects.get(0).getDefaultSubject()).isTrue();
        assertThat(subjects.get(0).getQuizIds()).containsExactly(quizId);

        // Deuxième passage (redémarrage) : rien ne bouge
        pedagogyService.placeUnlinkedClassQuizzes();
        assertThat(subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId)).hasSize(1);
    }

    @Test
    void quizzesWithoutClass_GoToTheCreatorsDefaultClass_OnlyOnce() throws Exception {
        User owner = newUser(UserRole.CREATOR, "Ousmane");
        String classId = createClass(owner);
        String alone1 = createQuiz(owner, "Quiz sans classe 1");
        String alone2 = createQuiz(owner, "Quiz sans classe 2");
        String assigned = createQuiz(owner, "Quiz déjà dans une classe");
        as(put("/classes/" + classId + "/quizzes/" + assigned), owner).andExpect(status().isOk());

        assertThat(pedagogyService.placeQuizzesWithoutClass()).isGreaterThanOrEqualTo(2);

        JsonNode classes = data(as(get("/classes"), owner).andExpect(status().isOk()));
        JsonNode defaultClass = null;
        int defaultClasses = 0;
        for (JsonNode c : classes) {
            if ("Classe par défaut".equals(c.at("/name").asText())) {
                defaultClass = c;
                defaultClasses++;
            }
        }
        assertThat(defaultClasses).isEqualTo(1);
        assertThat(defaultClass.at("/code").asText()).startsWith("DEF-");
        List<String> defaultQuizIds = assignedQuizIds(defaultClass.at("/id").asText());
        assertThat(defaultQuizIds).containsExactlyInAnyOrder(alone1, alone2);
        assertThat(assignedQuizIds(classId)).containsExactly(assigned);

        JsonNode program = program(defaultClass.at("/id").asText(), owner);
        assertThat(program.at("/units/0/title").asText()).isEqualTo("UE par défaut");
        assertThat(program.at("/units/0/subjects/0/title").asText()).isEqualTo("Matière par défaut");
        assertThat(program.at("/units/0/subjects/0/quizIds").size()).isEqualTo(2);

        // Reprise unique (déjà faite au démarrage) : un quiz retiré ensuite de toutes ses classes n'y revient pas
        as(delete("/classes/" + classId + "/quizzes/" + assigned), owner).andExpect(status().isOk());
        assertThat(pedagogyService.placeQuizzesWithoutClassOnce()).isZero();
        JsonNode removed = data(as(get("/quizzes/" + assigned), owner).andExpect(status().isOk()));
        assertThat(removed.at("/assignedClassIds").size()).isZero();
    }

    // ------------------------------------------------------------------ Forfait payant selon le profil

    @Test
    void eachProfileCanOnlyPayItsOwnPlan() throws Exception {
        User creator = newUser(UserRole.CREATOR, "Junior");
        User learner = newUser(UserRole.LEARNER, "Awa");

        ResultActions creatorLearnerPlan = withBody(post("/payments/initiate"),
                Map.of("paymentMethod", "PAYDUNYA", "planId", "LEARNER_PLUS"), creator).andExpect(status().isBadRequest());
        assertThat(message(creatorLearnerPlan)).contains("réservé aux comptes apprenants");

        ResultActions learnerStarter = withBody(post("/payments/initiate"),
                Map.of("paymentMethod", "PAYDUNYA", "planId", "STARTER"), learner).andExpect(status().isBadRequest());
        assertThat(message(learnerStarter)).contains("réservé aux comptes formateurs");

        withBody(post("/payments/initiate"), Map.of("paymentMethod", "PAYDUNYA", "planId", "STARTER"), creator)
                .andExpect(status().is2xxSuccessful());
        withBody(post("/payments/initiate"), Map.of("paymentMethod", "PAYDUNYA", "planId", "LEARNER_PLUS"), learner)
                .andExpect(status().is2xxSuccessful());
    }

    // ------------------------------------------------------------------ Lien de l'email de résultats

    @Test
    void resultsEmailButton_LeadsToAccountSpaceOrSignup() {
        User learner = newUser(UserRole.LEARNER, "Fatou");
        User creator = newUser(UserRole.CREATOR, "Junior");

        assertThat(emailService.resultsLink(learner.getEmail().toUpperCase())[0]).endsWith("/app/learner/dashboard");
        assertThat(emailService.resultsLink(creator.getEmail())[0]).endsWith("/app/dashboard");

        String[] guest = emailService.resultsLink("joueur.sans.compte@entreprise.com");
        assertThat(guest[0]).endsWith("/inscription?role=LEARNER&email=joueur.sans.compte%40entreprise.com");
        assertThat(guest[1]).contains("Créer mon compte");
    }
}
