package com.iahorizonplus.quizzboardbackend.repository;

import com.iahorizonplus.quizzboardbackend.entity.User;
import com.iahorizonplus.quizzboardbackend.entity.UserRole;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, String> {

    Optional<User> findByEmail(String email);

    boolean existsByEmail(String email);

    Optional<User> findFirstByRole(UserRole role);

    /** L'inscription affectait « Organisation Démo » à chaque nouveau compte : valeur fictive effacée. */
    @Modifying
    @Transactional
    @Query("update User u set u.organization = null where u.organization = 'Organisation Démo'")
    int clearDemoOrganization();

    /** Recherche par nom, prénom ou email (motif déjà en minuscules, ex. "%awa%"), hors comptes suspendus. */
    @Query("select u from User u where u.role = :role and u.id <> :excludedId "
            + "and (u.status is null or u.status <> 'SUSPENDED') "
            + "and (lower(u.email) like :pattern or lower(u.prenom) like :pattern or lower(u.nom) like :pattern "
            + "or lower(concat(u.prenom, ' ', u.nom)) like :pattern) order by u.prenom asc, u.nom asc")
    List<User> searchByRole(@Param("role") UserRole role, @Param("excludedId") String excludedId,
                            @Param("pattern") String pattern, Pageable pageable);

    /** Comptes dont l'email (comparé en minuscules) figure dans la liste, déjà en minuscules. */
    @Query("select u from User u where lower(u.email) in :emails")
    List<User> findByEmailsIgnoreCase(@Param("emails") Collection<String> emails);

    Optional<User> findByPasswordResetToken(String passwordResetToken);

    Optional<User> findByEmailVerificationToken(String token);
}
