package com.iahorizonplus.quizzboardbackend.config;

import com.iahorizonplus.quizzboardbackend.service.impl.PedagogyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Au démarrage (après les données initiales), reprise des quiz d'avant la gestion pédagogique :
 * <ul>
 *   <li>une seule fois par base : les quiz d'un formateur assignés à aucune classe rejoignent sa
 *       « Classe par défaut » ;</li>
 *   <li>à chaque démarrage (sans effet quand tout est rangé) : les quiz assignés à une classe sans être
 *       rattachés à une de ses matières rejoignent sa « Matière par défaut » (« UE par défaut »).</li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ClassQuizProgramMigration {

    private final PedagogyService pedagogyService;

    @EventListener(ApplicationReadyEvent.class)
    public void placeUnlinkedClassQuizzes() {
        try {
            int placed = pedagogyService.placeQuizzesWithoutClassOnce();
            if (placed > 0) {
                log.info("Quiz sans classe rangés dans la « Classe par défaut » de leur formateur : {} quiz.", placed);
            }
        } catch (Exception e) {
            log.warn("Rangement des quiz sans classe dans une classe par défaut impossible : {}", e.getMessage(), e);
        }
        try {
            int placed = pedagogyService.placeUnlinkedClassQuizzes();
            if (placed > 0) {
                log.info("Quiz des classes rangés dans la matière par défaut : {} quiz.", placed);
            }
        } catch (Exception e) {
            log.warn("Rangement des quiz des classes dans une matière impossible : {}", e.getMessage(), e);
        }
    }
}
