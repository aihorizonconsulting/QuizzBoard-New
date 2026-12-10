package com.iahorizonplus.quizzboardbackend.external;

import com.iahorizonplus.quizzboardbackend.entity.User;
import com.iahorizonplus.quizzboardbackend.entity.UserRole;
import com.iahorizonplus.quizzboardbackend.repository.UserRepository;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Les méthodes d'envoi interceptent toutes les exceptions : un gabarit HTML invalide
 * (ex. un % non échappé dans un .formatted()) ne fait que journaliser une erreur et
 * l'email n'est jamais envoyé. Ces tests vérifient que chaque gabarit se construit.
 */
@ExtendWith(MockitoExtension.class)
class SmtpEmailServiceTest {

    @Mock
    private JavaMailSender mailSender;

    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private SmtpEmailService emailService;

    private MimeMessage message;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(emailService, "fromEmail", "QuizzBoard <test@quizzboard.com>");
        ReflectionTestUtils.setField(emailService, "appBaseUrl", "https://quizzboard.com");
        ReflectionTestUtils.setField(emailService, "resetPasswordBaseUrl", "https://quizzboard.com/reinitialisation-mot-de-passe?token=");
        message = new MimeMessage((Session) null);
        when(mailSender.createMimeMessage()).thenReturn(message);
    }

    @Test
    @DisplayName("Résultat de quiz (classement général, participant éligible au certificat)")
    void quizCompletedEmail() throws Exception {
        emailService.sendQuizCompletedEmail("awa@example.com", "Awa Diop", "Bases de données SQL",
                85.5, 17, 20, 2, 12, true, "CERT-123", null);
        verify(mailSender).send(any(MimeMessage.class));

        String html = findHtml(message.getContent());
        assertThat(html).contains("Bases de données SQL", "Awa Diop");
        // Le bloc « Certificat Officiel Débloqué » a été retiré de l'email de résultat
        assertThat(html).doesNotContain("Certificat Officiel", "CERT-123", "Consulter mon certificat");
    }

    @Test
    @DisplayName("Liens des emails : adresse publique du site, jamais localhost ni dev (résultat, paiement, cours)")
    void emailLinksUsePublicAppUrl() throws Exception {
        emailService.sendQuizCompletedEmail("awa@example.com", "Awa Diop", "SQL", 90.0, 18, 20, 1, 3, true, "CERT-1", null);
        String result = findHtml(message.getContent());
        assertThat(result).contains("href=\"https://quizzboard.com").doesNotContain("localhost", "dev.quizzboard");
        // Adresse sans compte QuizzBoard : création du compte apprenant avec cet email (le tableau de bord lui est fermé)
        assertThat(result).contains("href=\"https://quizzboard.com/inscription?role=LEARNER&email=awa%40example.com\"",
                "Créer mon compte pour retrouver mes résultats");

        message = new MimeMessage((Session) null);
        when(mailSender.createMimeMessage()).thenReturn(message);
        when(userRepository.findByEmailsIgnoreCase(any())).thenReturn(java.util.List.of(
                User.builder().email("awa@example.com").role(UserRole.LEARNER).build()));
        emailService.sendQuizCompletedEmail("Awa@Example.com", "Awa Diop", "SQL", 90.0, 18, 20, 1, 3, false, null, null);
        assertThat(findHtml(message.getContent()))
                .contains("href=\"https://quizzboard.com/app/learner/dashboard\"", "Accéder à mon espace QuizzBoard");
        message = new MimeMessage((Session) null);
        when(mailSender.createMimeMessage()).thenReturn(message);
        emailService.sendPaymentSuccessEmail("awa@example.com", "Awa Diop", "STARTER", 999.0, "PD-1");
        String payment = findHtml(message.getContent());
        assertThat(payment).contains("https://quizzboard.com/app/subscription").doesNotContain("localhost", "dev.quizzboard");

        message = new MimeMessage((Session) null);
        when(mailSender.createMimeMessage()).thenReturn(message);
        emailService.sendCourseCompletedEmail("awa@example.com", "Awa Diop", "Docker", 5, true, "CERT-2");
        String course = findHtml(message.getContent());
        assertThat(course).contains("https://quizzboard.com/app/learner/certificates").doesNotContain("localhost", "dev.quizzboard");
    }

    private static String findHtml(Object content) throws Exception {
        if (content instanceof String text) {
            return text;
        }
        if (content instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                String html = findHtml(multipart.getBodyPart(i).getContent());
                if (html != null) {
                    return html;
                }
            }
        }
        return null;
    }

    @Test
    @DisplayName("Résultat de quiz (classe, sans certificat)")
    void quizCompletedEmailForClass() {
        emailService.sendQuizCompletedEmail("awa@example.com", "Awa Diop", "Bases de données SQL",
                40.0, 8, 20, 5, 30, false, null, "M2 GL 2026");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Réinitialisation du mot de passe")
    void passwordResetEmail() {
        emailService.sendPasswordResetEmail("awa@example.com", "Awa Diop", "token-123");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Bienvenue")
    void welcomeEmail() {
        emailService.sendWelcomeEmail("awa@example.com", "Awa Diop", "LEARNER");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Fin de cours")
    void courseCompletedEmail() {
        emailService.sendCourseCompletedEmail("awa@example.com", "Awa Diop", "Initiation à HTML", 8, true, "CERT-456");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Invitation")
    void invitationEmail() {
        emailService.sendInvitationEmail("awa@example.com", "Bakary Diassy", "Classe", "M2 GL 2026",
                "https://dev.quizzboard.com/invitation/abc", "Bienvenue dans la classe à 100 % !");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Réunion de communauté : date, lien de visio, lien vers la communauté sur le site public, HTML échappé")
    void communityMeetingEmail() throws Exception {
        emailService.sendCommunityMeetingEmail("awa@example.com", "Awa Diop", "Club Data <IA>", "Révision 100 % SQL",
                "samedi 25 octobre 2026 à 14h30", 90, "Google Meet", "https://meet.google.com/abc-defg-hij",
                "Bakary Diassy", "http://localhost:4200/app/learner/communities?communaute=c1&onglet=reunions", false);
        verify(mailSender).send(any(MimeMessage.class));
        String html = findHtml(message.getContent());
        assertThat(html).contains("Révision 100 % SQL", "samedi 25 octobre 2026 à 14h30", "90 min",
                "href=\"https://meet.google.com/abc-defg-hij\"", "https://quizzboard.com/app/learner/communities?communaute=c1",
                "Club Data &lt;IA&gt;").doesNotContain("localhost", "<IA>");
        assertThat(message.getSubject()).startsWith("Nouvelle réunion : Révision 100 % SQL");
    }

    @Test
    @DisplayName("Mot de passe modifié")
    void passwordChangedEmail() {
        emailService.sendPasswordChangedEmail("awa@example.com", "Awa Diop");
        verify(mailSender).send(any(MimeMessage.class));
    }

    @Test
    @DisplayName("Paiement confirmé")
    void paymentSuccessEmail() {
        emailService.sendPaymentSuccessEmail("awa@example.com", "Awa Diop", "STARTER", 9900.0, "PAY-789");
        verify(mailSender).send(any(MimeMessage.class));
    }
}
