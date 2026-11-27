package com.iahorizonplus.quizzboardbackend.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.iahorizonplus.quizzboardbackend.dto.response.RemedialPackResponse;
import com.iahorizonplus.quizzboardbackend.dto.response.RemedialQuotaResponse;
import com.iahorizonplus.quizzboardbackend.entity.*;
import com.iahorizonplus.quizzboardbackend.exception.BadRequestException;
import com.iahorizonplus.quizzboardbackend.exception.PlanRequiredException;
import com.iahorizonplus.quizzboardbackend.exception.ResourceNotFoundException;
import com.iahorizonplus.quizzboardbackend.repository.RemedialPackRepository;
import com.iahorizonplus.quizzboardbackend.repository.UserRepository;
import com.iahorizonplus.quizzboardbackend.service.LiveSessionService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Perfectionnement : après un quiz réussi à moins de 70 %, un parcours de remise à niveau (mini-cours et
 * quiz d'entraînement) est préparé pour l'apprenant. Le parcours est créé pour tous les apprenants, mais
 * son contenu n'est généré et consultable qu'avec l'abonnement Apprenant Plus. Avec cet abonnement,
 * l'apprenant peut aussi demander un cours sur un thème ou une notion à revoir (quota mensuel), suivre
 * sa lecture chapitre par chapitre et sa maîtrise au quiz d'entraînement.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RemedialService {

    /** Longueur maximale d'un thème demandé (une notion manquée reprend la question et sa bonne réponse). */
    static final int MAX_THEME_LENGTH = 600;

    private final RemedialPackRepository packRepository;
    private final UserRepository userRepository;
    private final RemedialGenerationWorker worker;
    private final ObjectMapper objectMapper;
    private final LiveSessionService liveSessionService;

    /**
     * Après un quiz terminé (seul ou en Live) : crée ou met à jour le parcours de l'apprenant s'il a obtenu
     * moins de 70 %.
     */
    @Transactional
    public void recordResult(Participation participation, Quiz quiz) {
        if (quiz == null
                || !LearningStatsService.COMPLETED.equalsIgnoreCase(participation.getStatus())
                || participation.getPercentage() >= LearningStatsService.PASS_THRESHOLD) {
            return;
        }
        User user = learnerOf(participation, quiz);
        if (!PlanAccess.isLearner(user)) {
            return;
        }
        List<String> notions = missedNotions(participation, quiz);
        RemedialPack pack = packRepository.findFirstByUserIdAndQuizId(user.getId(), quiz.getId())
                .orElseGet(() -> RemedialPack.builder().userId(user.getId()).quizId(quiz.getId()).build());
        pack.setQuizTitle(quiz.getTitle());
        pack.setParticipationId(participation.getId());
        pack.setScorePercent(participation.getPercentage());
        pack.setMissedNotions(toJson(notions));
        pack.setMissedCount(notions.size());
        RemedialPack saved = packRepository.save(pack);
        log.info("Remise à niveau enregistrée pour {} (quiz « {} », {} %).", user.getEmail(), quiz.getTitle(), participation.getPercentage());

        if (PlanAccess.hasLearnerPlus(user) && !RemedialPack.READY.equals(saved.getStatus())) {
            generateAfterCommit(saved.getId());
        }
    }

    /**
     * Compte de l'apprenant qui a joué. En Live, un élève rejoint souvent sans être connecté (PIN + nom + email) :
     * son résultat est alors rattaché au compte de l'email saisi en rejoignant, à condition que cet email figure
     * parmi les joueurs de cette session Live de ce quiz.
     */
    private User learnerOf(Participation participation, Quiz quiz) {
        if (participation.getUserId() != null) {
            return userRepository.findById(participation.getUserId()).orElse(null);
        }
        String email = participation.getParticipantEmail() == null ? "" : participation.getParticipantEmail().trim().toLowerCase();
        if (email.isEmpty() || participation.getLiveSessionId() == null
                || !liveSessionService.hasPlayerEmail(participation.getLiveSessionId(), quiz.getId(), email)) {
            return null;
        }
        return userRepository.findByEmail(email).orElse(null);
    }

    /** Parcours de l'apprenant (les parcours en attente sont préparés dès qu'il est abonné). */
    @Transactional
    public List<RemedialPackResponse> myPacks(String userId) {
        User user = requireUser(userId);
        boolean plus = PlanAccess.hasLearnerPlus(user);
        List<RemedialPack> packs = packRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        if (plus) {
            packs.stream().filter(this::needsGeneration).forEach(p -> generateAfterCommit(p.getId()));
        }
        return packs.stream().map(p -> toResponse(p, plus)).toList();
    }

    @Transactional(readOnly = true)
    public RemedialPackResponse getPack(String userId, String packId) {
        User user = requireUser(userId);
        RemedialPack pack = ownedPack(userId, packId);
        requireLearnerPlus(user);
        return toResponse(pack, true);
    }

    /** Relance la préparation d'un parcours (après un échec de l'IA). */
    @Transactional
    public RemedialPackResponse regenerate(String userId, String packId) {
        User user = requireUser(userId);
        RemedialPack pack = ownedPack(userId, packId);
        requireLearnerPlus(user);
        if (!RemedialPack.READY.equals(pack.getStatus())) {
            pack.setStatus(RemedialPack.PENDING);
            pack.setFailureReason(null);
            pack = packRepository.save(pack);
            generateAfterCommit(pack.getId());
        }
        return toResponse(pack, true);
    }

    /** Résultat d'un quiz d'entraînement (meilleur et dernier score conservés). */
    @Transactional
    public RemedialPackResponse recordPractice(String userId, String packId, double percentage) {
        User user = requireUser(userId);
        RemedialPack pack = ownedPack(userId, packId);
        requireLearnerPlus(user);
        double score = Math.max(0, Math.min(100, percentage));
        pack.setPracticeAttempts(pack.getPracticeAttempts() + 1);
        pack.setLastPracticeScore(score);
        pack.setBestPracticeScore(pack.getBestPracticeScore() == null ? score : Math.max(pack.getBestPracticeScore(), score));
        return toResponse(packRepository.save(pack), true);
    }

    /** Cours demandés ce mois-ci par l'apprenant et cours encore disponibles. */
    @Transactional(readOnly = true)
    public RemedialQuotaResponse quota(String userId) {
        User user = requireUser(userId);
        boolean plus = PlanAccess.hasLearnerPlus(user);
        int limit = PlanAccess.LEARNER_PLUS_MONTHLY_COURSES;
        int used = AiServiceImpl.aiCreditsUsedThisMonth(user);
        return new RemedialQuotaResponse(plus, used, limit, plus ? Math.max(0, limit - used) : 0);
    }

    /**
     * Cours demandé par l'apprenant sur un thème ou une notion à revoir (Apprenant Plus, quota mensuel).
     * La même demande encore en préparation est renvoyée telle quelle, sans consommer le quota ; une
     * préparation qui échoue peut être relancée sans le consommer non plus.
     */
    @Transactional
    public RemedialPackResponse requestThemeCourse(String userId, String rawTheme) {
        User user = requireUser(userId);
        requireLearnerPlus(user);
        String theme = normalizeTheme(rawTheme);
        String title = truncate(theme, 120);

        Optional<RemedialPack> inProgress = packRepository.findByUserIdOrderByUpdatedAtDesc(userId).stream()
                .filter(p -> p.isThemeCourse() && title.equalsIgnoreCase(p.getQuizTitle())
                        && (RemedialPack.PENDING.equals(p.getStatus()) || RemedialPack.GENERATING.equals(p.getStatus())))
                .findFirst();
        if (inProgress.isPresent()) {
            return toResponse(inProgress.get(), true);
        }

        int limit = PlanAccess.LEARNER_PLUS_MONTHLY_COURSES;
        int used = AiServiceImpl.aiCreditsUsedThisMonth(user);
        if (used >= limit) {
            throw new BadRequestException("quota", "Vous avez déjà demandé " + limit
                    + " cours ce mois-ci : votre quota Apprenant Plus sera renouvelé le 1er du mois prochain.");
        }
        user.setAiGenerationsPeriod(YearMonth.now().toString());
        user.setAiGenerationsCount(used + 1);
        userRepository.save(user);

        RemedialPack pack = packRepository.save(RemedialPack.builder()
                .userId(userId)
                .quizId("theme-" + UUID.randomUUID())
                .quizTitle(title)
                .origin(RemedialPack.ORIGIN_THEME)
                .missedNotions(toJson(List.of(theme)))
                .missedCount(0)
                .build());
        log.info("Cours de perfectionnement demandé par {} : « {} » ({}/{} ce mois-ci).", user.getEmail(), title, used + 1, limit);
        generateAfterCommit(pack.getId());
        return toResponse(pack, true);
    }

    /** Chapitre lu par l'apprenant (progression dans le cours). */
    @Transactional
    public RemedialPackResponse markChapterRead(String userId, String packId, int chapterOrder) {
        User user = requireUser(userId);
        RemedialPack pack = ownedPack(userId, packId);
        requireLearnerPlus(user);
        if (!RemedialPack.READY.equals(pack.getStatus())) {
            throw new BadRequestException("status", "Ce cours est encore en préparation.");
        }
        if (chapterOrder < 1 || chapterOrder > chapterCount(pack)) {
            throw new BadRequestException("chapter", "Ce chapitre n'existe pas dans ce cours.");
        }
        TreeSet<Integer> read = new TreeSet<>(readChaptersOf(pack));
        if (read.add(chapterOrder)) {
            pack.setReadChapters(toJson(read));
            pack = packRepository.save(pack);
        }
        return toResponse(pack, true);
    }

    private static String normalizeTheme(String raw) {
        String theme = raw == null ? "" : raw.trim().replaceAll("\\s+", " ");
        if (theme.length() < 3) {
            throw new BadRequestException("theme", "Précisez le thème ou la notion à revoir (au moins 3 caractères).");
        }
        if (theme.length() > MAX_THEME_LENGTH) {
            throw new BadRequestException("theme", "Le thème est trop long (" + MAX_THEME_LENGTH + " caractères au maximum).");
        }
        return theme;
    }

    private int chapterCount(RemedialPack pack) {
        try {
            return pack.getContent() == null ? 0 : objectMapper.readTree(pack.getContent()).path("chapters").size();
        } catch (Exception e) {
            return 0;
        }
    }

    private List<Integer> readChaptersOf(RemedialPack pack) {
        try {
            return pack.getReadChapters() == null ? List.of()
                    : objectMapper.readValue(pack.getReadChapters(), new TypeReference<List<Integer>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }

    private boolean needsGeneration(RemedialPack pack) {
        return RemedialPack.PENDING.equals(pack.getStatus())
                || (RemedialPack.GENERATING.equals(pack.getStatus()) && pack.getUpdatedAt() != null
                && pack.getUpdatedAt().isBefore(LocalDateTime.now().minusMinutes(RemedialGenerationWorker.STALE_GENERATION_MINUTES)));
    }

    /** La génération (appel à l'IA) démarre une fois le parcours enregistré en base. */
    private void generateAfterCommit(String packId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    worker.generateAsync(packId);
                }
            });
        } else {
            worker.generateAsync(packId);
        }
    }

    /** Questions manquées (ou sans réponse) avec leur bonne réponse, pour cibler le parcours. */
    public static List<String> missedNotions(Participation participation, Quiz quiz) {
        List<Question> questions = quiz.getQuestions() != null ? quiz.getQuestions() : List.of();
        Map<String, ParticipantAnswer> answers = new HashMap<>();
        if (participation.getAnswers() != null) {
            for (ParticipantAnswer answer : participation.getAnswers()) {
                if (answer.getQuestionId() != null) answers.put(answer.getQuestionId(), answer);
            }
        }
        List<String> notions = new ArrayList<>();
        for (Question question : questions) {
            ParticipantAnswer answer = answers.get(question.getId());
            if (answer != null && answer.isCorrect()) continue;
            String good = question.getChoices() == null ? "" : question.getChoices().stream()
                    .filter(Choice::isCorrect).map(Choice::getText).collect(Collectors.joining(" ; "));
            notions.add(truncate(question.getText(), 250) + (good.isBlank() ? "" : " — Bonne réponse : " + truncate(good, 200)));
        }
        return notions;
    }

    private RemedialPackResponse toResponse(RemedialPack pack, boolean plus) {
        JsonNode content = null;
        if (plus && RemedialPack.READY.equals(pack.getStatus()) && pack.getContent() != null) {
            try {
                content = objectMapper.readTree(pack.getContent());
            } catch (Exception e) {
                log.warn("Contenu illisible pour le parcours {} : {}", pack.getId(), e.getMessage());
            }
        }
        boolean mastered = pack.getBestPracticeScore() != null && pack.getBestPracticeScore() >= LearningStatsService.PASS_THRESHOLD;
        // Pour un cours demandé sur un thème, la « notion » est le thème lui-même : rien à afficher comme manqué
        List<String> notions = plus && !pack.isThemeCourse() ? worker.notionsOf(pack) : List.of();
        return new RemedialPackResponse(pack.getId(), pack.getQuizId(), pack.getQuizTitle(), pack.getScorePercent(),
                pack.getMissedCount(), pack.getStatus(), !plus, plus ? pack.getFailureReason() : null,
                pack.getBestPracticeScore(), pack.getPracticeAttempts(), pack.getCreatedAt(), pack.getUpdatedAt(),
                pack.getReadyAt(), notions, content,
                pack.isThemeCourse() ? RemedialPack.ORIGIN_THEME : RemedialPack.ORIGIN_QUIZ,
                readChaptersOf(pack), pack.getLastPracticeScore(), mastered);
    }

    private RemedialPack ownedPack(String userId, String packId) {
        return packRepository.findById(packId)
                .filter(p -> p.getUserId().equals(userId))
                .orElseThrow(() -> new ResourceNotFoundException("Parcours de perfectionnement introuvable."));
    }

    private User requireUser(String userId) {
        return userRepository.findById(userId).orElseThrow(() -> new ResourceNotFoundException("Utilisateur introuvable."));
    }

    private static void requireLearnerPlus(User user) {
        if (!PlanAccess.hasLearnerPlus(user)) {
            throw new PlanRequiredException(PlanAccess.LEARNER_PLUS_REQUIRED);
        }
    }

    private String toJson(Collection<?> values) {
        try {
            return objectMapper.writeValueAsString(values);
        } catch (Exception e) {
            return "[]";
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        String clean = value.trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }
}
