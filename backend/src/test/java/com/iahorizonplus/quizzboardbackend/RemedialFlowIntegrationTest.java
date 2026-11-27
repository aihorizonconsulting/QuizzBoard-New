package com.iahorizonplus.quizzboardbackend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.iahorizonplus.quizzboardbackend.entity.SubscriptionTier;
import com.iahorizonplus.quizzboardbackend.entity.User;
import com.iahorizonplus.quizzboardbackend.entity.UserRole;
import com.iahorizonplus.quizzboardbackend.repository.UserRepository;
import com.iahorizonplus.quizzboardbackend.security.JwtUtils;
import com.iahorizonplus.quizzboardbackend.service.AiService;
import com.iahorizonplus.quizzboardbackend.service.impl.PlanAccess;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Perfectionnement et contenus réservés à l'abonnement Apprenant Plus (parcours HTTP -> base H2) :
 * parcours créé après un quiz raté, verrouillé sans abonnement, généré et consultable avec Apprenant Plus ;
 * certificats verrouillés sans abonnement ; création de communauté par un apprenant.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RemedialFlowIntegrationTest {

    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private UserRepository userRepository;
    @Autowired private JwtUtils jwtUtils;
    @Autowired private PasswordEncoder passwordEncoder;

    @MockitoBean private AiService aiService;

    private User newUser(UserRole role) {
        return userRepository.save(User.builder()
                .prenom("Test").nom(role.name()).email(role.name().toLowerCase() + "-" + UUID.randomUUID() + "@test.local")
                .password(passwordEncoder.encode("Test1234!"))
                .role(role).subscriptionTier(SubscriptionTier.FREE).status("ACTIVE").build());
    }

    private void subscribeLearnerPlus(User user) {
        User fresh = userRepository.findById(user.getId()).orElseThrow();
        fresh.setSubscriptionTier(SubscriptionTier.LEARNER_PLUS);
        fresh.setSubscriptionExpiresAt(LocalDateTime.now().plusMonths(1));
        userRepository.save(fresh);
    }

    private String token(User user) {
        return "Bearer " + jwtUtils.generateToken(user.getEmail(), user.getRole().name());
    }

    private JsonNode send(ResultActions actions) throws Exception {
        return json.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private ResultActions postAs(String url, Object body, User user) throws Exception {
        return mvc.perform(post(url).header("Authorization", token(user))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private ResultActions getAs(String url, User user) throws Exception {
        return mvc.perform(get(url).header("Authorization", token(user)));
    }

    private String createQuiz(User creator, int questionsCount) throws Exception {
        List<Map<String, Object>> questions = new ArrayList<>();
        for (int i = 1; i <= questionsCount; i++) {
            questions.add(Map.of("id", "q-" + i, "text", "Question " + i, "type", "SINGLE_CHOICE",
                    "timeLimitSeconds", 30, "points", 100, "order", i,
                    "choices", List.of(
                            Map.of("id", "c1", "text", "Bonne réponse " + i, "isCorrect", true, "order", 1),
                            Map.of("id", "c2", "text", "Mauvaise réponse " + i, "isCorrect", false, "order", 2))));
        }
        Map<String, Object> payload = Map.of("title", "Les jointures SQL", "category", "Data", "difficulty", "MEDIUM",
                "status", "PUBLISHED", "visibility", "PUBLIC", "questionsCount", questionsCount, "questions", questions,
                "createdAt", LocalDate.now().toString());
        return send(postAs("/quizzes", payload, creator).andExpect(status().isCreated())).at("/data/id").asText();
    }

    /** Réponses au quiz : les « goodAnswers » premières questions justes, les suivantes fausses. */
    private List<Map<String, Object>> answers(String quizId, User viewer, int goodAnswers) throws Exception {
        JsonNode quiz = send(getAs("/quizzes/" + quizId, viewer)).at("/data");
        List<Map<String, Object>> answers = new ArrayList<>();
        int index = 0;
        for (JsonNode q : quiz.at("/questions")) {
            boolean wantGood = index++ < goodAnswers;
            String choiceId = null;
            for (JsonNode c : q.at("/choices")) {
                if (c.at("/isCorrect").asBoolean() == wantGood) choiceId = c.at("/id").asText();
            }
            answers.add(Map.of("questionId", q.at("/id").asText(), "selectedChoiceIds", List.of(choiceId), "timeSpentSeconds", 2));
        }
        return answers;
    }

    /** Joue le quiz connecté : les « goodAnswers » premières questions justes, les suivantes fausses. */
    private JsonNode play(String quizId, User learner, int goodAnswers) throws Exception {
        return send(postAs("/participations", Map.of("quizId", quizId, "participantName", "Test LEARNER", "status", "COMPLETED",
                "timeTotalSeconds", 6, "answers", answers(quizId, learner, goodAnswers)), learner).andExpect(status().isCreated())).at("/data");
    }

    /** Joue le quiz dans un Live sans être connecté (comme un élève qui rejoint avec le PIN, son nom et son email). */
    private JsonNode playLiveAsGuest(String quizId, String liveId, String email, int goodAnswers, User viewer) throws Exception {
        Map<String, Object> payload = Map.of("quizId", quizId, "liveSessionId", liveId, "participantName", "Élève Live",
                "participantEmail", email, "status", "COMPLETED", "timeTotalSeconds", 6, "answers", answers(quizId, viewer, goodAnswers));
        return send(mvc.perform(post("/participations").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(payload)))
                .andExpect(status().isCreated())).at("/data");
    }

    private ObjectNode generatedContent() {
        ObjectNode content = json.createObjectNode();
        content.putArray("chapters").addObject().put("order", 1).put("title", "Revoir les jointures")
                .put("summary", "INNER JOIN et LEFT JOIN").put("content", "Un **INNER JOIN** ne garde que les lignes communes.").put("estimatedMinutes", 5);
        ObjectNode question = content.putArray("questions").addObject();
        question.put("id", "rq-1").put("text", "Que renvoie un LEFT JOIN ?").put("type", "SINGLE_CHOICE")
                .put("timeLimitSeconds", 30).put("points", 100).put("order", 1).put("explanation", "Toutes les lignes de gauche.");
        question.putArray("choices").addObject().put("id", "rc-1").put("text", "Toutes les lignes de la table de gauche").put("isCorrect", true).put("order", 1);
        return content;
    }

    private JsonNode waitForStatus(User learner, String expected) throws Exception {
        JsonNode pack = null;
        for (int i = 0; i < 60; i++) {
            pack = send(getAs("/remedial/my", learner)).at("/data/0");
            if (expected.equals(pack.at("/status").asText())) return pack;
            Thread.sleep(100);
        }
        return pack;
    }

    @Test
    void failedQuiz_LockedWithoutLearnerPlus_GeneratedAndUsableWithLearnerPlus() throws Exception {
        when(aiService.generateRemedialContent(anyString(), anyDouble(), anyList())).thenReturn(generatedContent());
        String quizId = createQuiz(newUser(UserRole.CREATOR), 3);
        User learner = newUser(UserRole.LEARNER);

        JsonNode participation = play(quizId, learner, 1);
        assertThat(participation.at("/percentage").asDouble()).isLessThan(70.0);

        // Sans abonnement : le parcours existe, verrouillé, sans contenu ni appel à l'IA
        JsonNode packs = send(getAs("/remedial/my", learner).andExpect(status().isOk())).at("/data");
        assertThat(packs.size()).isEqualTo(1);
        JsonNode pack = packs.get(0);
        assertThat(pack.at("/locked").asBoolean()).isTrue();
        assertThat(pack.at("/missedCount").asInt()).isEqualTo(2);
        assertThat(pack.at("/missedNotions").size()).isZero();
        assertThat(pack.at("/content").isNull() || pack.at("/content").isMissingNode()).isTrue();
        verify(aiService, never()).generateRemedialContent(anyString(), anyDouble(), anyList());
        JsonNode refused = send(getAs("/remedial/" + pack.at("/id").asText(), learner).andExpect(status().isForbidden()));
        assertThat(refused.at("/message").asText()).contains("Apprenant Plus");

        // Avec Apprenant Plus : le parcours est préparé puis consultable
        subscribeLearnerPlus(learner);
        pack = waitForStatus(learner, "READY");
        assertThat(pack.at("/status").asText()).isEqualTo("READY");
        assertThat(pack.at("/locked").asBoolean()).isFalse();
        JsonNode full = send(getAs("/remedial/" + pack.at("/id").asText(), learner).andExpect(status().isOk())).at("/data");
        assertThat(full.at("/content/chapters").size()).isEqualTo(1);
        assertThat(full.at("/content/questions/0/choices/0/isCorrect").asBoolean()).isTrue();
        assertThat(full.at("/missedNotions").toString()).contains("Question 2", "Bonne réponse 2").doesNotContain("Question 1 ");
        verify(aiService).generateRemedialContent(eq("Les jointures SQL"), anyDouble(), argThat(list -> list.size() == 2));

        JsonNode practiced = send(postAs("/remedial/" + pack.at("/id").asText() + "/practice", Map.of("percentage", 80), learner)
                .andExpect(status().isOk())).at("/data");
        assertThat(practiced.at("/bestPracticeScore").asDouble()).isEqualTo(80.0);
        assertThat(practiced.at("/practiceAttempts").asInt()).isEqualTo(1);

        // Un parcours n'est visible que par son propriétaire
        getAs("/remedial/" + pack.at("/id").asText(), newUser(UserRole.LEARNER)).andExpect(status().isNotFound());
    }

    @Test
    void themeCourse_LearnerPlusOnly_GeneratedThenReadAndPractised() throws Exception {
        when(aiService.generateThemeCourseContent(anyString())).thenReturn(generatedContent());
        User learner = newUser(UserRole.LEARNER);

        // Sans Apprenant Plus : aucun cours ne peut être demandé
        JsonNode refused = send(postAs("/remedial/courses", Map.of("theme", "Les jointures SQL"), learner).andExpect(status().isForbidden()));
        assertThat(refused.at("/message").asText()).contains("Apprenant Plus");
        assertThat(send(getAs("/remedial/quota", learner)).at("/data/remaining").asInt()).isZero();
        verify(aiService, never()).generateThemeCourseContent(anyString());

        subscribeLearnerPlus(learner);
        postAs("/remedial/courses", Map.of("theme", "ab"), learner).andExpect(status().isBadRequest());

        JsonNode created = send(postAs("/remedial/courses", Map.of("theme", "  Les   jointures SQL "), learner)
                .andExpect(status().isCreated())).at("/data");
        assertThat(created.at("/origin").asText()).isEqualTo("THEME");
        assertThat(created.at("/quizTitle").asText()).isEqualTo("Les jointures SQL");

        JsonNode pack = waitForStatus(learner, "READY");
        assertThat(pack.at("/status").asText()).isEqualTo("READY");
        assertThat(pack.at("/missedNotions").size()).isZero();
        verify(aiService).generateThemeCourseContent("Les jointures SQL");
        verify(aiService, never()).generateRemedialContent(anyString(), anyDouble(), anyList());
        JsonNode quota = send(getAs("/remedial/quota", learner)).at("/data");
        assertThat(quota.at("/used").asInt()).isEqualTo(1);
        assertThat(quota.at("/remaining").asInt()).isEqualTo(PlanAccess.LEARNER_PLUS_MONTHLY_COURSES - 1);

        // Lecture : progression par chapitre (une seule fois par chapitre, chapitres existants uniquement)
        String id = pack.at("/id").asText();
        JsonNode read = send(postAs("/remedial/" + id + "/chapters/1/read", Map.of(), learner).andExpect(status().isOk())).at("/data");
        assertThat(read.at("/readChapters").toString()).isEqualTo("[1]");
        read = send(postAs("/remedial/" + id + "/chapters/1/read", Map.of(), learner).andExpect(status().isOk())).at("/data");
        assertThat(read.at("/readChapters").toString()).isEqualTo("[1]");
        postAs("/remedial/" + id + "/chapters/5/read", Map.of(), learner).andExpect(status().isBadRequest());

        // Quiz associé : dernier score, meilleur score et maîtrise (70 % ou plus)
        JsonNode practiced = send(postAs("/remedial/" + id + "/practice", Map.of("percentage", 50), learner)).at("/data");
        assertThat(practiced.at("/mastered").asBoolean()).isFalse();
        practiced = send(postAs("/remedial/" + id + "/practice", Map.of("percentage", 85), learner)).at("/data");
        practiced = send(postAs("/remedial/" + id + "/practice", Map.of("percentage", 40), learner)).at("/data");
        assertThat(practiced.at("/practiceAttempts").asInt()).isEqualTo(3);
        assertThat(practiced.at("/bestPracticeScore").asDouble()).isEqualTo(85.0);
        assertThat(practiced.at("/lastPracticeScore").asDouble()).isEqualTo(40.0);
        assertThat(practiced.at("/mastered").asBoolean()).isTrue();

        // Le cours n'est lisible que par l'apprenant qui l'a demandé
        User other = newUser(UserRole.LEARNER);
        subscribeLearnerPlus(other);
        postAs("/remedial/" + id + "/chapters/1/read", Map.of(), other).andExpect(status().isNotFound());
    }

    @Test
    void themeCourse_MonthlyQuotaIsEnforced() throws Exception {
        User learner = newUser(UserRole.LEARNER);
        subscribeLearnerPlus(learner);
        User fresh = userRepository.findById(learner.getId()).orElseThrow();
        fresh.setAiGenerationsPeriod(YearMonth.now().toString());
        fresh.setAiGenerationsCount(PlanAccess.LEARNER_PLUS_MONTHLY_COURSES);
        userRepository.save(fresh);

        JsonNode refused = send(postAs("/remedial/courses", Map.of("theme", "Les fractions"), learner).andExpect(status().isBadRequest()));
        assertThat(refused.at("/message").asText()).contains("quota");
        assertThat(send(getAs("/remedial/quota", learner)).at("/data/remaining").asInt()).isZero();

        // Le quota repart à zéro chaque mois
        fresh = userRepository.findById(learner.getId()).orElseThrow();
        fresh.setAiGenerationsPeriod(YearMonth.now().minusMonths(1).toString());
        userRepository.save(fresh);
        postAs("/remedial/courses", Map.of("theme", "Les fractions"), learner).andExpect(status().isCreated());
    }

    @Test
    void failedLiveQuiz_GuestPlayer_PackForTheLearnerAccountOfTheJoinEmail() throws Exception {
        User creator = newUser(UserRole.CREATOR);
        String quizId = createQuiz(creator, 3);
        User learner = newUser(UserRole.LEARNER);
        User absent = newUser(UserRole.LEARNER);

        String liveId = send(postAs("/live-sessions", Map.of("quizId", quizId, "quizTitle", "Les jointures SQL",
                "totalQuestions", 3, "timePerQuestionSeconds", 20), creator).andExpect(status().isCreated())).at("/data/id").asText();
        // L'élève rejoint le Live sans être connecté, avec l'email de son compte apprenant
        mvc.perform(post("/live-sessions/" + liveId + "/join").contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("nickname", "Awa", "email", learner.getEmail().toUpperCase()))))
                .andExpect(status().isOk());

        JsonNode participation = playLiveAsGuest(quizId, liveId, learner.getEmail(), 1, creator);
        assertThat(participation.at("/percentage").asDouble()).isLessThan(70.0);

        JsonNode packs = send(getAs("/remedial/my", learner).andExpect(status().isOk())).at("/data");
        assertThat(packs.size()).isEqualTo(1);
        assertThat(packs.get(0).at("/quizTitle").asText()).isEqualTo("Les jointures SQL");
        assertThat(packs.get(0).at("/missedCount").asInt()).isEqualTo(2);

        // Email absent de la liste des joueurs de ce Live : aucun parcours n'est rattaché à ce compte
        playLiveAsGuest(quizId, liveId, absent.getEmail(), 0, creator);
        assertThat(send(getAs("/remedial/my", absent)).at("/data").size()).isZero();
    }

    @Test
    void passedQuizOrCreator_NoRemedialPack() throws Exception {
        User creator = newUser(UserRole.CREATOR);
        String quizId = createQuiz(creator, 3);
        User learner = newUser(UserRole.LEARNER);
        play(quizId, learner, 3);
        assertThat(send(getAs("/remedial/my", learner)).at("/data").size()).isZero();

        User otherCreator = newUser(UserRole.CREATOR);
        play(quizId, otherCreator, 0);
        assertThat(send(getAs("/remedial/my", otherCreator)).at("/data").size()).isZero();
    }

    @Test
    void certificates_LockedWithoutLearnerPlus() throws Exception {
        String quizId = createQuiz(newUser(UserRole.CREATOR), 2);
        User learner = newUser(UserRole.LEARNER);
        String certificateId = play(quizId, learner, 2).at("/certificateId").asText();
        assertThat(certificateId).isNotBlank();

        JsonNode locked = send(getAs("/certificates/my", learner).andExpect(status().isOk())).at("/data/0");
        assertThat(locked.at("/locked").asBoolean()).isTrue();
        assertThat(locked.at("/quizTitle").asText()).isEqualTo("Les jointures SQL");
        assertThat(locked.at("/verificationCode").isNull()).isTrue();
        JsonNode refused = send(getAs("/certificates/" + certificateId, learner).andExpect(status().isForbidden()));
        assertThat(refused.at("/message").asText()).contains("Apprenant Plus");

        subscribeLearnerPlus(learner);
        JsonNode unlocked = send(getAs("/certificates/my", learner)).at("/data/0");
        assertThat(unlocked.at("/locked").asBoolean()).isFalse();
        assertThat(unlocked.at("/verificationCode").asText()).startsWith("QZ-");
        getAs("/certificates/" + certificateId, learner).andExpect(status().isOk());
    }

    @Test
    void learner_CanCreateOneCommunityOnFreePlan() throws Exception {
        User learner = newUser(UserRole.LEARNER);
        Map<String, Object> community = Map.of("name", "Révisions BAC " + UUID.randomUUID(), "description", "Entraide", "category", "Data & IA", "isPrivate", false);
        JsonNode created = send(postAs("/communities", community, learner).andExpect(status().isCreated())).at("/data");
        assertThat(created.at("/creatorId").asText()).isEqualTo(learner.getId());

        JsonNode refused = send(postAs("/communities", Map.of("name", "Deuxième", "description", "x", "category", "Data & IA"), learner)
                .andExpect(status().isBadRequest()));
        assertThat(refused.toString()).contains("Apprenant Plus");

        subscribeLearnerPlus(learner);
        postAs("/communities", Map.of("name", "Deuxième", "description", "x", "category", "Data & IA"), learner).andExpect(status().isCreated());
    }
}
