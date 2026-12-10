package com.iahorizonplus.quizzboardbackend.config;

import com.iahorizonplus.quizzboardbackend.service.impl.PedagogyService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Au démarrage (après les données initiales), range dans la « Matière par défaut » de leur classe
 * (« UE par défaut ») les quiz assignés à une classe sans être rattachés à une de ses matières : c'est le cas
 * des quiz assignés avant la gestion pédagogique. Idempotent : sans effet quand tout est déjà rangé.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ClassQuizProgramMigration {

    private final PedagogyService pedagogyService;

    @EventListener(ApplicationReadyEvent.class)
    public void placeUnlinkedClassQuizzes() {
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
