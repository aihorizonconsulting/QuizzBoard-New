package com.iahorizonplus.quizzboardbackend.service.impl;

import com.iahorizonplus.quizzboardbackend.dto.request.PedagogyRequests.SubjectForm;
import com.iahorizonplus.quizzboardbackend.dto.request.PedagogyRequests.TeacherAssignment;
import com.iahorizonplus.quizzboardbackend.dto.request.PedagogyRequests.UnitForm;
import com.iahorizonplus.quizzboardbackend.dto.response.PedagogyViews.*;
import com.iahorizonplus.quizzboardbackend.entity.*;
import com.iahorizonplus.quizzboardbackend.exception.BadRequestException;
import com.iahorizonplus.quizzboardbackend.exception.ForbiddenException;
import com.iahorizonplus.quizzboardbackend.exception.ResourceNotFoundException;
import com.iahorizonplus.quizzboardbackend.exception.UnauthorizedException;
import com.iahorizonplus.quizzboardbackend.external.SmtpEmailService;
import com.iahorizonplus.quizzboardbackend.repository.*;
import com.iahorizonplus.quizzboardbackend.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Gestion pédagogique d'une classe : Promotion → Classe → UE → Matières, et affectation des matières
 * à d'autres enseignants.
 * <ul>
 *   <li>Le propriétaire de la classe (ou un administrateur) garde le contrôle total : UE, matières,
 *       affectations et contenus de toutes les matières.</li>
 *   <li>Un enseignant affecté accède à la classe au travers de ses matières : élèves et résultats, quiz et
 *       cours rattachés (il ne rattache que ses propres contenus), lancement des Live.</li>
 *   <li>Les droits sont vérifiés à chaque requête : un enseignant désaffecté perd l'accès immédiatement.</li>
 *   <li>Le programme d'une promotion archivée est en lecture seule.</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PedagogyService {

    static final int MAX_TITLE_LENGTH = 150;
    static final int MAX_CODE_LENGTH = 30;
    static final int MAX_TEACHERS_PER_SUBJECT = 10;
    static final String DEFAULT_UNIT_TITLE = "UE par défaut";
    static final String DEFAULT_SUBJECT_TITLE = "Matière par défaut";
    static final String DEFAULT_CLASS_NAME = "Classe par défaut";
    /** Reprise unique : un quiz retiré ensuite de toutes ses classes ne doit pas y revenir au redémarrage. */
    static final String DEFAULT_CLASS_MIGRATION = "2026-12-10-quiz-sans-classe-vers-classe-par-defaut";
    private static final Pattern EMAIL = Pattern.compile("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");

    private final ClasseRepository classeRepository;
    private final PromotionRepository promotionRepository;
    private final TeachingUnitRepository unitRepository;
    private final SubjectRepository subjectRepository;
    private final StudentRepository studentRepository;
    private final UserRepository userRepository;
    private final QuizRepository quizRepository;
    private final CourseRepository courseRepository;
    private final LearningStatsService learningStatsService;
    private final NotificationService notificationService;
    private final SmtpEmailService emailService;
    private final DataMigrationRepository migrationRepository;

    // ------------------------------------------------------------------ Programme d'une classe

    @Transactional(readOnly = true)
    public ClassProgram program(String classId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Classe classe = classe(classId);
        boolean owner = isOwner(classe, actor);
        if (!owner
                && !isTeacherOfClass(classId, actor)
                && !studentRepository.existsByClasseIdAndEmailIgnoreCase(classId, actor.getEmail())) {
            throw new ForbiddenException("Vous n'avez pas accès au programme de cette classe.");
        }
        return toProgram(classe, actor, owner);
    }

    // ------------------------------------------------------------------ UE

    @Transactional
    public ClassProgram createUnit(String classId, UnitForm form, String actorEmail) {
        User actor = requireUser(actorEmail);
        Classe classe = classe(classId);
        requireOwner(classe, actor);
        requireEditable(classe);
        if (form == null) throw new BadRequestException("title", "L'intitulé de l'UE est obligatoire.");
        TeachingUnit unit = new TeachingUnit();
        unit.setClassId(classId);
        applyUnit(unit, form, true);
        unit.setPosition((int) unitRepository.countByClassId(classId));
        unitRepository.save(unit);
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram updateUnit(String unitId, UnitForm form, String actorEmail) {
        User actor = requireUser(actorEmail);
        TeachingUnit unit = unit(unitId);
        Classe classe = classe(unit.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);
        if (form != null) applyUnit(unit, form, false);
        unitRepository.save(unit);
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram deleteUnit(String unitId, String actorEmail) {
        User actor = requireUser(actorEmail);
        TeachingUnit unit = unit(unitId);
        Classe classe = classe(unit.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);
        List<Subject> subjects = subjectRepository.findByUnitIdOrderByPositionAscCreatedAtAsc(unitId);
        subjects.forEach(s -> notifyRemoval(s, classe, actor, "La matière « " + s.getTitle() + " » a été supprimée"));
        Set<String> quizIds = subjects.stream().flatMap(s -> s.getQuizIds().stream()).collect(Collectors.toSet());
        subjectRepository.deleteAll(subjects);
        unitRepository.delete(unit);
        unitRepository.flush();
        renumberUnits(classe.getId());
        withdrawUnlinkedQuizzes(classe, quizIds);
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram reorderUnits(String classId, List<String> ids, String actorEmail) {
        User actor = requireUser(actorEmail);
        Classe classe = classe(classId);
        requireOwner(classe, actor);
        requireEditable(classe);
        List<TeachingUnit> units = unitRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId);
        applyOrder(units, ids, TeachingUnit::getId, TeachingUnit::setPosition, "La liste ne correspond pas aux UE de la classe.");
        unitRepository.saveAll(units);
        return toProgram(classe, actor, true);
    }

    // ------------------------------------------------------------------ Matières

    @Transactional
    public ClassProgram createSubject(String unitId, SubjectForm form, String actorEmail) {
        User actor = requireUser(actorEmail);
        TeachingUnit unit = unit(unitId);
        Classe classe = classe(unit.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);
        if (form == null) throw new BadRequestException("title", "L'intitulé de la matière est obligatoire.");
        Subject subject = new Subject();
        subject.setUnitId(unitId);
        subject.setClassId(classe.getId());
        applySubject(subject, form, true);
        subject.setPosition((int) subjectRepository.countByUnitId(unitId));
        subjectRepository.save(subject);
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram updateSubject(String subjectId, SubjectForm form, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);
        if (form != null) {
            applySubject(subject, form, false);
            String previousUnitId = subject.getUnitId();
            if (!isBlank(form.unitId()) && !form.unitId().equals(previousUnitId)) {
                TeachingUnit target = unitRepository.findById(form.unitId())
                        .filter(u -> u.getClassId().equals(classe.getId()))
                        .orElseThrow(() -> new BadRequestException("unitId", "Choisissez une UE de cette classe."));
                subject.setUnitId(target.getId());
                subject.setPosition((int) subjectRepository.countByUnitId(target.getId()));
                subjectRepository.saveAndFlush(subject);
                renumberSubjects(previousUnitId);
            }
        }
        subjectRepository.save(subject);
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram deleteSubject(String subjectId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);
        notifyRemoval(subject, classe, actor, "La matière « " + subject.getTitle() + " » a été supprimée");
        Set<String> quizIds = new HashSet<>(subject.getQuizIds());
        subjectRepository.delete(subject);
        subjectRepository.flush();
        renumberSubjects(subject.getUnitId());
        withdrawUnlinkedQuizzes(classe, quizIds);
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram reorderSubjects(String unitId, List<String> ids, String actorEmail) {
        User actor = requireUser(actorEmail);
        TeachingUnit unit = unit(unitId);
        Classe classe = classe(unit.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);
        List<Subject> subjects = subjectRepository.findByUnitIdOrderByPositionAscCreatedAtAsc(unitId);
        applyOrder(subjects, ids, Subject::getId, Subject::setPosition, "La liste ne correspond pas aux matières de l'UE.");
        subjectRepository.saveAll(subjects);
        return toProgram(classe, actor, true);
    }

    // ------------------------------------------------------------------ Affectation des enseignants

    /** Comptes formateurs correspondant à un nom ou un email (3 caractères minimum, email masqué). */
    @Transactional(readOnly = true)
    public List<TeacherCandidate> searchTeachers(String query, String actorEmail) {
        User actor = requireUser(actorEmail);
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT).replace("%", "").replace("_", "");
        if (q.length() < 3) {
            return List.of();
        }
        return userRepository.searchByRole(UserRole.CREATOR, actor.getId(), "%" + q + "%", PageRequest.of(0, 8)).stream()
                .map(u -> new TeacherCandidate(u.getId(), u.getName(), maskEmail(u.getEmail()), u.getAvatarUrl()))
                .toList();
    }

    @Transactional
    public ClassProgram assignTeacher(String subjectId, TeacherAssignment body, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        requireOwner(classe, actor);
        requireEditable(classe);

        User teacher;
        String email;
        if (body != null && !isBlank(body.userId())) {
            teacher = userRepository.findById(body.userId())
                    .orElseThrow(() -> new ResourceNotFoundException("Enseignant introuvable."));
            email = key(teacher.getEmail());
        } else {
            email = body == null ? "" : key(body.email());
            if (email.isEmpty()) {
                throw new BadRequestException("email", "Indiquez l'email de l'enseignant ou choisissez-le dans la recherche.");
            }
            if (!EMAIL.matcher(email).matches()) {
                throw new BadRequestException("email", "Adresse email invalide.");
            }
            teacher = userByEmail(email).orElse(null);
        }
        if (teacher != null && teacher.getRole() == UserRole.LEARNER) {
            throw new BadRequestException("email", "Ce compte est un compte apprenant : l'enseignant doit utiliser un compte formateur.");
        }
        if (teacher != null && teacher.getId().equals(classe.getCreatorId())) {
            throw new BadRequestException("email", "Il s'agit du propriétaire de la classe : il gère déjà toutes ses matières.");
        }
        if (subject.getTeacherEmails().contains(email)) {
            throw new BadRequestException("email", "Cet enseignant est déjà affecté à cette matière.");
        }
        if (subject.getTeacherEmails().size() >= MAX_TEACHERS_PER_SUBJECT) {
            throw new BadRequestException("email", "Une matière peut avoir au plus " + MAX_TEACHERS_PER_SUBJECT + " enseignants.");
        }
        subject.getTeacherEmails().add(email);
        subjectRepository.save(subject);

        String owner = actor.getName();
        String place = "« " + subject.getTitle() + " » (classe " + classe.getName() + ")";
        if (teacher != null) {
            notify(teacher, "Nouvelle matière : " + subject.getTitle(),
                    owner + " vous a affecté la matière " + place + ". Retrouvez-la dans « Mes matières ».",
                    "/app/matieres/" + subject.getId());
        }
        String name = teacher != null ? teacher.getName() : null;
        boolean hasAccount = teacher != null;
        afterCommit(() -> emailService.sendTeachingAssignmentEmail(email, name, owner, subject.getTitle(),
                classe.getName(), true, hasAccount,
                hasAccount ? "http://localhost:4200/app/matieres/" + subject.getId()
                        : "http://localhost:4200/inscription?email=" + URLEncoder.encode(email, StandardCharsets.UTF_8)));
        return toProgram(classe, actor, true);
    }

    @Transactional
    public ClassProgram unassignTeacher(String subjectId, String teacherEmail, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        requireOwner(classe, actor);
        String email = key(teacherEmail);
        if (!subject.getTeacherEmails().remove(email)) {
            throw new ResourceNotFoundException("Cet enseignant n'est pas affecté à cette matière.");
        }
        subjectRepository.save(subject);
        notifyTeacherRemoved(email, subject, classe, actor, "Vous n'êtes plus affecté à la matière");
        return toProgram(classe, actor, true);
    }

    // ------------------------------------------------------------------ Espace « Mes matières »

    @Transactional(readOnly = true)
    public List<MySubject> mySubjects(String actorEmail) {
        User actor = requireUser(actorEmail);
        if (actor.getRole() == UserRole.LEARNER) return List.of();
        List<Subject> subjects = subjectRepository.findByTeacherEmail(key(actor.getEmail()));
        if (subjects.isEmpty()) return List.of();
        Map<String, Classe> classes = byId(classeRepository.findAllById(ids(subjects, Subject::getClassId)), Classe::getId);
        Map<String, TeachingUnit> units = byId(unitRepository.findAllById(ids(subjects, Subject::getUnitId)), TeachingUnit::getId);
        List<MySubject> result = new ArrayList<>();
        for (Subject s : subjects) {
            Classe c = classes.get(s.getClassId());
            TeachingUnit u = units.get(s.getUnitId());
            if (c == null || u == null) continue;
            result.add(new MySubject(s.getId(), s.getTitle(), s.getCoefficient(), s.getHours(), u.getCode(), u.getTitle(),
                    c.getId(), c.getName(), c.getCode(), c.getColor(), c.getPromotionLabel(), c.getCreatorName(),
                    c.getStudentsCount(), s.getQuizIds().size(), s.getCourseIds().size()));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public SubjectDetail subjectDetail(String subjectId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        boolean owner = requireSubjectAccess(subject, classe, actor);
        return toDetail(subject, classe, actor, owner);
    }

    // ------------------------------------------------------------------ Contenus d'une matière

    @Transactional
    public SubjectDetail attachQuiz(String subjectId, String quizId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        boolean owner = requireSubjectAccess(subject, classe, actor);
        requireEditable(classe);
        Quiz quiz = quizRepository.findById(quizId).orElseThrow(() -> new ResourceNotFoundException("Quiz introuvable."));
        if (!owner && !actor.getId().equals(quiz.getCreatorId())) {
            throw new ForbiddenException("Vous ne pouvez rattacher que vos propres quiz à cette matière.");
        }
        subject.getQuizIds().add(quiz.getId());
        if (!classe.getAssignedQuizIds().contains(quiz.getId())) classe.getAssignedQuizIds().add(quiz.getId());
        if (!quiz.getAssignedClassIds().contains(classe.getId())) quiz.getAssignedClassIds().add(classe.getId());
        subjectRepository.save(subject);
        classeRepository.save(classe);
        quizRepository.save(quiz);
        return toDetail(subject, classe, actor, owner);
    }

    /** Retire le quiz de la matière ; il n'est plus proposé à la classe sauf s'il reste dans une autre de ses matières. */
    @Transactional
    public SubjectDetail detachQuiz(String subjectId, String quizId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        boolean owner = requireSubjectAccess(subject, classe, actor);
        requireEditable(classe);
        if (!subject.getQuizIds().remove(quizId)) {
            throw new ResourceNotFoundException("Ce quiz n'est pas rattaché à cette matière.");
        }
        subjectRepository.saveAndFlush(subject);
        withdrawUnlinkedQuizzes(classe, Set.of(quizId));
        return toDetail(subject, classe, actor, owner);
    }

    @Transactional
    public SubjectDetail attachCourse(String subjectId, String courseId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        boolean owner = requireSubjectAccess(subject, classe, actor);
        requireEditable(classe);
        Course course = courseRepository.findById(courseId).orElseThrow(() -> new ResourceNotFoundException("Cours introuvable."));
        if (!owner && !actor.getId().equals(course.getCreatorId())) {
            throw new ForbiddenException("Vous ne pouvez rattacher que vos propres cours à cette matière.");
        }
        subject.getCourseIds().add(course.getId());
        if (!classe.getAssignedCourseIds().contains(course.getId())) classe.getAssignedCourseIds().add(course.getId());
        if (!course.getAssignedClassIds().contains(classe.getId())) {
            course.getAssignedClassIds().add(classe.getId());
            course.getAssignedClassNames().add(classe.getName());
        }
        subjectRepository.save(subject);
        classeRepository.save(classe);
        courseRepository.save(course);
        return toDetail(subject, classe, actor, owner);
    }

    @Transactional
    public SubjectDetail detachCourse(String subjectId, String courseId, String actorEmail) {
        User actor = requireUser(actorEmail);
        Subject subject = subject(subjectId);
        Classe classe = classe(subject.getClassId());
        boolean owner = requireSubjectAccess(subject, classe, actor);
        requireEditable(classe);
        if (!subject.getCourseIds().remove(courseId)) {
            throw new ResourceNotFoundException("Ce cours n'est pas rattaché à cette matière.");
        }
        subjectRepository.saveAndFlush(subject);
        boolean usedElsewhere = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId()).stream()
                .anyMatch(s -> s.getCourseIds().contains(courseId));
        if (!usedElsewhere) {
            classe.getAssignedCourseIds().remove(courseId);
            classeRepository.save(classe);
            courseRepository.findById(courseId).ifPresent(c -> {
                int index = c.getAssignedClassIds().indexOf(classe.getId());
                if (index >= 0) {
                    c.getAssignedClassIds().remove(index);
                    if (index < c.getAssignedClassNames().size()) c.getAssignedClassNames().remove(index);
                    courseRepository.save(c);
                }
            });
        }
        return toDetail(subject, classe, actor, owner);
    }

    // ------------------------------------------------------------------ Accès utilisés par les autres services

    /** Enseignant (compte formateur) affecté à au moins une matière de la classe. */
    @Transactional(readOnly = true)
    public boolean isTeacherOfClass(String classId, User user) {
        return user != null && user.getRole() != UserRole.LEARNER
                && subjectRepository.existsByClassIdAndTeacherEmail(classId, key(user.getEmail()));
    }

    // ------------------------------------------------------------------ Règle : quiz d'une classe ⇒ matière d'une UE

    /**
     * Rattache un quiz que l'on assigne à la classe : à la matière choisie (qui doit appartenir à la classe),
     * sinon il garde sa matière actuelle, sinon il rejoint la matière par défaut de la classe (créée au besoin
     * dans l'« UE par défaut »). Un quiz assigné à une classe est ainsi toujours dans une matière d'une UE.
     */
    @Transactional
    public void placeQuizInProgram(Classe classe, String quizId, String subjectId) {
        List<Subject> subjects = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId());
        if (!isBlank(subjectId)) {
            Subject target = subjects.stream().filter(s -> s.getId().equals(subjectId)).findFirst()
                    .orElseThrow(() -> new BadRequestException("subjectId", "Choisissez une matière de cette classe."));
            target.getQuizIds().add(quizId);
            subjectRepository.save(target);
            return;
        }
        if (subjects.stream().anyMatch(s -> s.getQuizIds().contains(quizId))) return;
        Subject fallback = defaultSubject(classe, subjects);
        fallback.getQuizIds().add(quizId);
        subjectRepository.save(fallback);
    }

    /** Le quiz est retiré de la classe : il quitte aussi les matières de cette classe. */
    @Transactional
    public void removeQuizFromClassProgram(String classId, String quizId) {
        for (Subject s : subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId)) {
            if (s.getQuizIds().remove(quizId)) subjectRepository.save(s);
        }
    }

    /** Le quiz est supprimé : il quitte toutes les matières. */
    @Transactional
    public void removeQuizEverywhere(String quizId) {
        for (Subject s : subjectRepository.findByQuizId(quizId)) {
            s.getQuizIds().remove(quizId);
            subjectRepository.save(s);
        }
    }

    /**
     * Reprise de l'existant (au démarrage, sans effet si tout est déjà rangé) : les quiz assignés à une classe
     * sans être rattachés à une de ses matières rejoignent sa matière par défaut. Retourne le nombre de quiz rangés.
     */
    @Transactional
    public int placeUnlinkedClassQuizzes() {
        int placed = 0;
        for (Classe classe : classeRepository.findAll()) {
            List<String> assigned = classe.getAssignedQuizIds();
            if (assigned == null || assigned.isEmpty()) continue;
            List<Subject> subjects = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId());
            Set<String> linked = subjects.stream().flatMap(s -> s.getQuizIds().stream()).collect(Collectors.toSet());
            Set<String> existing = ids(quizRepository.findAllById(new HashSet<>(assigned)), Quiz::getId);
            List<String> unlinked = assigned.stream()
                    .filter(id -> existing.contains(id) && !linked.contains(id))
                    .distinct()
                    .toList();
            if (unlinked.isEmpty()) continue;
            Subject fallback = defaultSubject(classe, subjects);
            fallback.getQuizIds().addAll(unlinked);
            subjectRepository.save(fallback);
            placed += unlinked.size();
            log.info("Classe {} : {} quiz rangé(s) dans « {} ».", classe.getId(), unlinked.size(), fallback.getTitle());
        }
        return placed;
    }

    /**
     * Reprise unique (au premier démarrage qui la contient) : les quiz d'un formateur qui ne sont assignés à
     * aucune classe rejoignent sa « Classe par défaut », créée pour l'occasion, dans « UE par défaut » →
     * « Matière par défaut ». Retourne le nombre de quiz rangés (0 si la reprise a déjà été faite).
     */
    @Transactional
    public int placeQuizzesWithoutClassOnce() {
        if (migrationRepository.existsById(DEFAULT_CLASS_MIGRATION)) return 0;
        int placed = placeQuizzesWithoutClass();
        migrationRepository.save(new DataMigration(DEFAULT_CLASS_MIGRATION, java.time.LocalDateTime.now()));
        return placed;
    }

    /** Range les quiz sans classe de chaque formateur dans une nouvelle « Classe par défaut » (voir ci-dessus). */
    @Transactional
    public int placeQuizzesWithoutClass() {
        // Une classe peut référencer un quiz dont la liste de classes est désynchronisée : il a déjà une classe
        Set<String> inClasses = classeRepository.findAll().stream()
                .flatMap(c -> c.getAssignedQuizIds().stream())
                .collect(Collectors.toSet());
        Map<String, List<Quiz>> byCreator = new LinkedHashMap<>();
        for (Quiz quiz : quizRepository.findWithoutClass()) {
            if (isBlank(quiz.getCreatorId()) || inClasses.contains(quiz.getId())) continue;
            byCreator.computeIfAbsent(quiz.getCreatorId(), k -> new ArrayList<>()).add(quiz);
        }
        int placed = 0;
        for (Map.Entry<String, List<Quiz>> entry : byCreator.entrySet()) {
            User creator = userRepository.findById(entry.getKey()).orElse(null);
            if (creator == null || creator.getRole() != UserRole.CREATOR) continue;
            Classe classe = createDefaultClass(creator);
            Subject subject = defaultSubject(classe, new ArrayList<>());
            for (Quiz quiz : entry.getValue()) {
                classe.getAssignedQuizIds().add(quiz.getId());
                quiz.getAssignedClassIds().add(classe.getId());
                subject.getQuizIds().add(quiz.getId());
            }
            classeRepository.save(classe);
            quizRepository.saveAll(entry.getValue());
            subjectRepository.save(subject);
            placed += entry.getValue().size();
            log.info("Formateur {} : {} quiz sans classe rangé(s) dans « {} » ({}).", creator.getId(), entry.getValue().size(),
                    DEFAULT_CLASS_NAME, classe.getCode());
        }
        return placed;
    }

    private Classe createDefaultClass(User creator) {
        Classe classe = new Classe();
        classe.setName(DEFAULT_CLASS_NAME);
        classe.setCode(uniqueDefaultClassCode());
        classe.setLevel("Tous niveaux");
        classe.setDescription("Classe créée automatiquement pour ranger vos quiz qui n'étaient assignés à aucune classe. "
                + "Vous pouvez la renommer, y inviter des élèves ou déplacer ses quiz.");
        classe.setCreatorId(creator.getId());
        classe.setCreatorName(creator.getName());
        classe.setColor("#0F172A");
        classe.setStudents(new ArrayList<>());
        classe.setAssignedQuizIds(new ArrayList<>());
        classe.setAssignedCourseIds(new ArrayList<>());
        return classeRepository.save(classe);
    }

    private String uniqueDefaultClassCode() {
        String alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        Random random = new java.security.SecureRandom();
        while (true) {
            StringBuilder code = new StringBuilder("DEF-");
            for (int i = 0; i < 6; i++) code.append(alphabet.charAt(random.nextInt(alphabet.length())));
            if (!classeRepository.existsByCodeIgnoreCase(code.toString())) return code.toString();
        }
    }

    /** Les quiz qui ne sont plus dans aucune matière de la classe ne sont plus proposés à la classe. */
    private void withdrawUnlinkedQuizzes(Classe classe, Collection<String> quizIds) {
        if (quizIds.isEmpty()) return;
        Set<String> stillLinked = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId()).stream()
                .flatMap(s -> s.getQuizIds().stream())
                .collect(Collectors.toSet());
        List<String> withdrawn = quizIds.stream().filter(id -> !stillLinked.contains(id)).toList();
        if (withdrawn.isEmpty()) return;
        classe.getAssignedQuizIds().removeAll(withdrawn);
        classeRepository.save(classe);
        for (Quiz quiz : quizRepository.findAllById(withdrawn)) {
            if (quiz.getAssignedClassIds().remove(classe.getId())) quizRepository.save(quiz);
        }
    }

    private Subject defaultSubject(Classe classe, List<Subject> subjects) {
        Optional<Subject> existing = subjects.stream().filter(s -> Boolean.TRUE.equals(s.getDefaultSubject())).findFirst();
        if (existing.isPresent()) return existing.get();
        TeachingUnit unit = new TeachingUnit();
        unit.setClassId(classe.getId());
        unit.setTitle(DEFAULT_UNIT_TITLE);
        unit.setCredits(0);
        unit.setCoefficient(1.0);
        unit.setPosition((int) unitRepository.countByClassId(classe.getId()));
        unit = unitRepository.save(unit);
        Subject subject = new Subject();
        subject.setUnitId(unit.getId());
        subject.setClassId(classe.getId());
        subject.setTitle(DEFAULT_SUBJECT_TITLE);
        subject.setCoefficient(1.0);
        subject.setHours(0);
        subject.setPosition(0);
        subject.setDefaultSubject(true);
        return subjectRepository.save(subject);
    }

    /** Suppression d'une classe : ses UE et matières disparaissent avec elle. */
    @Transactional
    public void deleteProgramOfClass(Classe classe, User actor) {
        List<Subject> subjects = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId());
        subjects.forEach(s -> notifyRemoval(s, classe, actor, "La classe « " + classe.getName() + " » a été supprimée"));
        subjectRepository.deleteAll(subjects);
        unitRepository.deleteByClassId(classe.getId());
    }

    // ------------------------------------------------------------------ Construction des réponses

    private ClassProgram toProgram(Classe classe, User actor, boolean owner) {
        List<TeachingUnit> units = unitRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId());
        List<Subject> subjects = subjectRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classe.getId());
        Map<String, User> teachers = teachersByEmail(subjects);
        Map<String, List<SubjectItem>> byUnit = new LinkedHashMap<>();
        for (Subject s : subjects) {
            byUnit.computeIfAbsent(s.getUnitId(), k -> new ArrayList<>()).add(toItem(s, teachers, actor, owner));
        }
        List<UnitItem> unitItems = new ArrayList<>();
        int credits = 0;
        int hours = 0;
        for (TeachingUnit u : units) {
            List<SubjectItem> items = byUnit.getOrDefault(u.getId(), List.of());
            int unitHours = items.stream().mapToInt(i -> i.hours() == null ? 0 : i.hours()).sum();
            credits += u.getCredits() == null ? 0 : u.getCredits();
            hours += unitHours;
            unitItems.add(new UnitItem(u.getId(), u.getClassId(), u.getCode(), u.getTitle(), u.getCredits(),
                    u.getCoefficient(), u.getPosition(), items, unitHours));
        }
        return new ClassProgram(classe.getId(), classe.getName(), classe.getCode(), classe.getPromotionId(),
                classe.getPromotionLabel(), classe.getCreatorName(), owner, unitItems,
                new Totals(units.size(), subjects.size(), credits, hours));
    }

    private SubjectItem toItem(Subject s, Map<String, User> teachers, User actor, boolean owner) {
        String me = key(actor.getEmail());
        List<Teacher> list = s.getTeacherEmails().stream().sorted().map(email -> {
            User u = teachers.get(email);
            boolean registered = u != null && u.getRole() != UserRole.LEARNER;
            String visibleEmail = owner || email.equals(me) ? email : maskEmail(email);
            return new Teacher(u != null ? u.getId() : null, registered ? u.getName() : email.substring(0, email.indexOf('@')),
                    visibleEmail, u != null ? u.getAvatarUrl() : null, registered);
        }).toList();
        return new SubjectItem(s.getId(), s.getUnitId(), s.getClassId(), s.getTitle(), s.getCoefficient(), s.getHours(),
                s.getPosition(), list, s.getQuizIds().size(), s.getCourseIds().size(), s.getTeacherEmails().contains(me),
                List.copyOf(s.getQuizIds()), Boolean.TRUE.equals(s.getDefaultSubject()));
    }

    private SubjectDetail toDetail(Subject subject, Classe classe, User actor, boolean owner) {
        TeachingUnit unit = unit(subject.getUnitId());
        SubjectItem item = toItem(subject, teachersByEmail(List.of(subject)), actor, owner);
        List<QuizItem> quizzes = quizRepository.findAllById(subject.getQuizIds()).stream()
                .map(q -> new QuizItem(q.getId(), q.getTitle(), q.getCategory(), q.getQuestionsCount(), q.getCreatorName(),
                        actor.getId().equals(q.getCreatorId()),
                        q.getParticipationsCount() == null ? 0 : q.getParticipationsCount(),
                        q.getAverageScorePercent() == null ? 0.0 : q.getAverageScorePercent()))
                .sorted(Comparator.comparing(QuizItem::title, String.CASE_INSENSITIVE_ORDER))
                .toList();
        List<CourseItem> courses = courseRepository.findAllById(subject.getCourseIds()).stream()
                .map(c -> new CourseItem(c.getId(), c.getTitle(), c.getCategory(), c.getCoverImage(),
                        c.getChapters() == null ? 0 : c.getChapters().size(), c.getCreatorName(),
                        actor.getId().equals(c.getCreatorId())))
                .sorted(Comparator.comparing(CourseItem::title, String.CASE_INSENSITIVE_ORDER))
                .toList();
        List<Student> students = studentRepository.findByClasseId(classe.getId());
        Set<String> existingQuizIds = quizzes.stream().map(QuizItem::id).collect(Collectors.toSet());
        learningStatsService.fillStudentResults(students, existingQuizIds);
        List<StudentResult> results = students.stream()
                .sorted(Comparator.comparing((Student s) -> s.getNom() == null ? "" : s.getNom(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(s -> s.getPrenom() == null ? "" : s.getPrenom(), String.CASE_INSENSITIVE_ORDER))
                .map(s -> new StudentResult(s.getId(), s.getPrenom(), s.getNom(), s.getEmail(), s.getAvatarUrl(),
                        s.getQuizzesCompletedCount() == null ? 0 : s.getQuizzesCompletedCount(), existingQuizIds.size(),
                        s.getAverageScorePercent() == null ? 0.0 : s.getAverageScorePercent()))
                .toList();
        return new SubjectDetail(item, unit.getCode(), unit.getTitle(), classe.getId(), classe.getName(), classe.getCode(),
                classe.getPromotionLabel(), classe.getCreatorName(), owner, liveAllowed(classe), quizzes, courses, results);
    }

    private Map<String, User> teachersByEmail(Collection<Subject> subjects) {
        Set<String> emails = subjects.stream().flatMap(s -> s.getTeacherEmails().stream()).collect(Collectors.toSet());
        if (emails.isEmpty()) return Map.of();
        return userRepository.findByEmailsIgnoreCase(emails).stream()
                .collect(Collectors.toMap(u -> key(u.getEmail()), Function.identity(), (a, b) -> a));
    }

    // ------------------------------------------------------------------ Règles

    private void applyUnit(TeachingUnit unit, UnitForm form, boolean creating) {
        if (creating || form.title() != null) {
            unit.setTitle(requiredTitle(form.title(), "L'intitulé de l'UE est obligatoire.",
                    "L'intitulé de l'UE ne doit pas dépasser " + MAX_TITLE_LENGTH + " caractères."));
        }
        if (form.code() != null) {
            String code = form.code().trim().toUpperCase(Locale.ROOT);
            if (code.length() > MAX_CODE_LENGTH) {
                throw new BadRequestException("code", "Le code de l'UE ne doit pas dépasser " + MAX_CODE_LENGTH + " caractères.");
            }
            if (!code.isEmpty()) {
                boolean taken = unit.getId() == null
                        ? unitRepository.existsByClassIdAndCodeIgnoreCase(unit.getClassId(), code)
                        : unitRepository.existsByClassIdAndCodeIgnoreCaseAndIdNot(unit.getClassId(), code, unit.getId());
                if (taken) {
                    throw new BadRequestException("code", "Le code « " + code + " » est déjà utilisé par une autre UE de cette classe.");
                }
            }
            unit.setCode(code.isEmpty() ? null : code);
        }
        if (form.credits() != null) {
            if (form.credits() < 0 || form.credits() > 60) {
                throw new BadRequestException("credits", "Les crédits doivent être compris entre 0 et 60.");
            }
            unit.setCredits(form.credits());
        } else if (creating) {
            unit.setCredits(0);
        }
        unit.setCoefficient(coefficient(form.coefficient(), unit.getCoefficient(), creating));
    }

    private void applySubject(Subject subject, SubjectForm form, boolean creating) {
        if (creating || form.title() != null) {
            subject.setTitle(requiredTitle(form.title(), "L'intitulé de la matière est obligatoire.",
                    "L'intitulé de la matière ne doit pas dépasser " + MAX_TITLE_LENGTH + " caractères."));
        }
        subject.setCoefficient(coefficient(form.coefficient(), subject.getCoefficient(), creating));
        if (form.hours() != null) {
            if (form.hours() < 0 || form.hours() > 2000) {
                throw new BadRequestException("hours", "Le volume horaire doit être compris entre 0 et 2000 heures.");
            }
            subject.setHours(form.hours());
        } else if (creating) {
            subject.setHours(0);
        }
    }

    private static String requiredTitle(String value, String missing, String tooLong) {
        String title = value == null ? "" : value.trim();
        if (title.isEmpty()) throw new BadRequestException("title", missing);
        if (title.length() > MAX_TITLE_LENGTH) throw new BadRequestException("title", tooLong);
        return title;
    }

    private static Double coefficient(Double value, Double current, boolean creating) {
        if (value == null) return creating ? Double.valueOf(1.0) : current;
        if (value < 0 || value > 100 || value.isNaN()) {
            throw new BadRequestException("coefficient", "Le coefficient doit être compris entre 0 et 100.");
        }
        return value;
    }

    private static <T> void applyOrder(List<T> items, List<String> ids, Function<T, String> idOf,
                                       java.util.function.BiConsumer<T, Integer> setPosition, String mismatch) {
        Set<String> current = items.stream().map(idOf).collect(Collectors.toSet());
        if (ids == null || ids.size() != items.size() || !current.equals(new HashSet<>(ids))) {
            throw new BadRequestException("ids", mismatch);
        }
        Map<String, T> byId = items.stream().collect(Collectors.toMap(idOf, Function.identity()));
        for (int i = 0; i < ids.size(); i++) {
            setPosition.accept(byId.get(ids.get(i)), i);
        }
    }

    private void renumberUnits(String classId) {
        List<TeachingUnit> units = unitRepository.findByClassIdOrderByPositionAscCreatedAtAsc(classId);
        for (int i = 0; i < units.size(); i++) units.get(i).setPosition(i);
        unitRepository.saveAll(units);
    }

    private void renumberSubjects(String unitId) {
        List<Subject> subjects = subjectRepository.findByUnitIdOrderByPositionAscCreatedAtAsc(unitId);
        for (int i = 0; i < subjects.size(); i++) subjects.get(i).setPosition(i);
        subjectRepository.saveAll(subjects);
    }

    private boolean isOwner(Classe classe, User actor) {
        return actor.getRole() == UserRole.ADMIN || actor.getId().equals(classe.getCreatorId());
    }

    private void requireOwner(Classe classe, User actor) {
        if (!isOwner(classe, actor)) {
            throw new ForbiddenException("Seul le propriétaire de la classe peut modifier son programme et ses affectations.");
        }
    }

    /** Propriétaire de la classe (true) ou enseignant affecté à la matière (false) ; sinon accès refusé. */
    private boolean requireSubjectAccess(Subject subject, Classe classe, User actor) {
        if (isOwner(classe, actor)) return true;
        if (actor.getRole() != UserRole.LEARNER && subject.getTeacherEmails().contains(key(actor.getEmail()))) return false;
        throw new ForbiddenException("Vous n'êtes pas (ou plus) affecté à cette matière.");
    }

    private void requireEditable(Classe classe) {
        Promotion promotion = promotionOf(classe);
        if (promotion != null && promotion.getStatus() == PromotionStatus.ARCHIVED) {
            throw new BadRequestException("promotion", "La promotion « " + promotion.getName() + " » est archivée : le programme de la classe est en lecture seule.");
        }
    }

    /** Comme pour la classe : Live possible sans promotion ou pendant une promotion en cours. */
    private boolean liveAllowed(Classe classe) {
        Promotion promotion = promotionOf(classe);
        return promotion == null || promotion.getStatus() == PromotionStatus.IN_PROGRESS;
    }

    private Promotion promotionOf(Classe classe) {
        return isBlank(classe.getPromotionId()) ? null : promotionRepository.findById(classe.getPromotionId()).orElse(null);
    }

    // ------------------------------------------------------------------ Notifications

    private void notifyRemoval(Subject subject, Classe classe, User actor, String reason) {
        for (String email : subject.getTeacherEmails()) {
            notifyTeacherRemoved(email, subject, classe, actor, reason);
        }
    }

    private void notifyTeacherRemoved(String email, Subject subject, Classe classe, User actor, String reason) {
        Optional<User> teacher = userByEmail(email);
        String title = reason.startsWith("Vous") ? reason + " « " + subject.getTitle() + " »" : reason;
        teacher.ifPresent(t -> notify(t, title.length() > 250 ? title.substring(0, 250) : title,
                actor.getName() + " a retiré votre accès à la matière « " + subject.getTitle() + " » (classe " + classe.getName() + ").",
                "/app/mes-matieres"));
        String name = teacher.map(User::getName).orElse(null);
        String owner = actor.getName();
        afterCommit(() -> emailService.sendTeachingAssignmentEmail(email, name, owner, subject.getTitle(), classe.getName(),
                false, teacher.isPresent(), "http://localhost:4200/app/mes-matieres"));
    }

    private void notify(User user, String title, String message, String link) {
        notificationService.sendNotification(Notification.builder()
                .userId(user.getId())
                .type("CLASS")
                .title(title.length() > 250 ? title.substring(0, 250) : title)
                .message(message)
                .actionLink(link)
                .build());
    }

    private static void afterCommit(Runnable action) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
        } else {
            action.run();
        }
    }

    // ------------------------------------------------------------------ Utilitaires

    private User requireUser(String email) {
        if (email == null) throw new UnauthorizedException("Authentification requise.");
        return userRepository.findByEmail(email)
                .orElseThrow(() -> new UnauthorizedException("Utilisateur introuvable : reconnectez-vous."));
    }

    private Optional<User> userByEmail(String email) {
        return userRepository.findByEmailsIgnoreCase(List.of(key(email))).stream().findFirst();
    }

    private Classe classe(String id) {
        return classeRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Classe introuvable."));
    }

    private TeachingUnit unit(String id) {
        return unitRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("UE introuvable."));
    }

    private Subject subject(String id) {
        return subjectRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Matière introuvable."));
    }

    static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    /** « fatou.sow@ecole.sn » → « fa•••@ecole.sn ». */
    static String maskEmail(String email) {
        if (email == null || !email.contains("@")) return "";
        int at = email.indexOf('@');
        return email.substring(0, Math.min(2, at)) + "•••" + email.substring(at);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static <T> Set<String> ids(Collection<T> items, Function<T, String> idOf) {
        return items.stream().map(idOf).collect(Collectors.toSet());
    }

    private static <T> Map<String, T> byId(Collection<T> items, Function<T, String> idOf) {
        return items.stream().collect(Collectors.toMap(idOf, Function.identity(), (a, b) -> a));
    }
}
