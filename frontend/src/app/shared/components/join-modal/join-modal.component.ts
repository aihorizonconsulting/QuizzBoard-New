import { Component, effect, inject, signal, untracked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { HttpErrorResponse } from '@angular/common/http';
import { JoinModalService } from '../../../core/services/join-modal.service';
import { QuizPlayerModalService } from '../../../core/services/quiz-player-modal.service';
import { QuizService } from '../../../core/services/quiz.service';
import { AuthService } from '../../../core/services/auth.service';
import { LiveSyncService } from '../../../core/services/live-sync.service';
import { BackendLiveSession, LiveSessionService } from '../../../core/services/live-session.service';
import { JOIN_MESSAGES, JoinCodeService } from '../../../core/services/join-code.service';
import { IconComponent } from '../icon/icon.component';

@Component({
  selector: 'app-join-modal',
  standalone: true,
  imports: [CommonModule, FormsModule, IconComponent],
  template: `
    @if (joinModalService.isOpen()) {
      <div class="modal-backdrop animate-fade-in" (click)="close()">
        <div class="join-modal-card card animate-scale-up" (click)="$event.stopPropagation()">
          <!-- Close button -->
          <button type="button" class="btn-close" (click)="close()" title="Fermer">
            <app-icon name="x" [size]="18" color="var(--color-text-secondary)"></app-icon>
          </button>

          <!-- Header -->
          <div class="modal-header">
            <div class="pin-icon-wrap">
              <app-icon name="play" [size]="24" color="var(--color-navy)"></app-icon>
            </div>
            <h2 class="modal-title">Rejoindre un Quiz Live</h2>
            <p class="modal-subtitle">Entrez le code PIN communiqué par votre enseignant. Vous patienterez en salle d'attente jusqu'à ce qu'il lance le Live.</p>
          </div>

          <!-- Form -->
          <form (ngSubmit)="handleJoin()" class="join-form">
            <div class="form-group">
              <label class="form-label">Code PIN ou code de partage *</label>
              <div class="input-icon-wrap">
                <app-icon name="zap" [size]="16" color="var(--color-navy)" class="field-icon"></app-icon>
                <input
                  type="text"
                  [ngModel]="code()"
                  (ngModelChange)="code.set($event); codeError.set('')"
                  name="code"
                  placeholder="ex: 842 109"
                  class="giant-pin-input"
                  [class.input-error]="codeError()"
                  autocomplete="off"
                  inputmode="text"
                  required>
              </div>
              @if (codeError()) {
                <span class="field-error-msg">
                  <app-icon name="alert" [size]="13" color="var(--color-danger)"></app-icon>
                  <span>{{ codeError() }}</span>
                </span>
              }
            </div>

            <div class="form-group">
              <label class="form-label">Votre prénom ou pseudo *</label>
              <div class="input-icon-wrap">
                <app-icon name="user" [size]="16" color="var(--color-text-secondary)" class="field-icon"></app-icon>
                <input
                  type="text"
                  [ngModel]="nickname()"
                  (ngModelChange)="nickname.set($event); nicknameError.set('')"
                  name="nickname"
                  placeholder="ex: Fatou Sow"
                  class="input-field"
                  [class.input-error]="nicknameError()"
                  autocomplete="name"
                  required>
              </div>
              @if (nicknameError()) {
                <span class="field-error-msg">
                  <app-icon name="alert" [size]="13" color="var(--color-danger)"></app-icon>
                  <span>{{ nicknameError() }}</span>
                </span>
              }
            </div>

            <div class="form-group">
              <label class="form-label">Votre adresse email * <small style="color: var(--color-text-secondary); font-weight: normal;">(pour recevoir votre score et votre rang)</small></label>
              <div class="input-icon-wrap">
                <app-icon name="mail" [size]="16" color="var(--color-text-secondary)" class="field-icon"></app-icon>
                <input
                  type="email"
                  [ngModel]="email()"
                  (ngModelChange)="email.set($event); emailError.set('')"
                  name="email"
                  placeholder="ex: fatou.sow@etudiant.univ.sn"
                  class="input-field"
                  [class.input-error]="emailError()"
                  autocomplete="email"
                  inputmode="email"
                  required>
              </div>
              @if (emailError()) {
                <span class="field-error-msg">
                  <app-icon name="alert" [size]="13" color="var(--color-danger)"></app-icon>
                  <span>{{ emailError() }}</span>
                </span>
              }
            </div>

            <button
              type="submit"
              class="btn btn-primary btn-full btn-lg"
              [class.is-loading]="isJoining()"
              [disabled]="isJoining()">
              @if (isJoining()) {
                <span class="btn-spinner"></span>
                <span>Recherche du Live...</span>
              } @else {
                <app-icon name="play" [size]="17" color="var(--color-navy)"></app-icon>
                <span>Rejoindre la partie</span>
              }
            </button>
          </form>

          <!-- Footer reassurance -->
          <div class="modal-foot">
            <app-icon name="shield" [size]="13" color="var(--color-text-secondary)"></app-icon>
            <span>100% Gratuit et sans inscription requise pour les participants.</span>
          </div>
        </div>
      </div>
    }
  `,
  styles: [`
    .modal-backdrop {
      position: fixed;
      inset: 0;
      background: rgba(3, 36, 71, 0.45);
      backdrop-filter: blur(6px);
      -webkit-backdrop-filter: blur(6px);
      z-index: 9999;
      display: flex;
      align-items: center;
      justify-content: center;
      padding: 16px;
    }

    .join-modal-card {
      position: relative;
      width: 100%;
      max-width: 440px;
      padding: 32px 28px;
      background: #FFFFFF;
      border: 1px solid var(--color-border);
      border-radius: var(--radius-xl);
      box-shadow: 0 16px 36px rgba(3, 36, 71, 0.16);
      text-align: center;
    }

    .btn-close {
      position: absolute;
      top: 16px;
      right: 16px;
      width: 32px;
      height: 32px;
      border-radius: 50%;
      border: none;
      background: var(--color-background);
      cursor: pointer;
      display: flex;
      align-items: center;
      justify-content: center;
      transition: all 0.15s ease;

      &:hover {
        background: #E2E8F0;
        transform: rotate(90deg);
      }
    }

    .modal-header {
      display: flex;
      flex-direction: column;
      align-items: center;
      gap: 6px;
      margin-bottom: 22px;

      .pin-icon-wrap {
        width: 52px;
        height: 52px;
        border-radius: 50%;
        background: var(--color-primary-light);
        display: flex;
        align-items: center;
        justify-content: center;
        margin-bottom: 6px;
        box-shadow: 0 4px 12px rgba(255, 196, 0, 0.25);
      }

      .modal-title {
        font-size: 20px;
        font-weight: 800;
        color: var(--color-navy);
        margin: 0;
      }

      .modal-subtitle {
        font-size: 12.5px;
        color: var(--color-text-secondary);
        margin: 0;
        line-height: 1.4;
      }
    }

    .join-form {
      display: flex;
      flex-direction: column;
      gap: 16px;
      text-align: left;

      .form-group {
        display: flex;
        flex-direction: column;
        gap: 6px;

        .form-label {
          font-size: 12px;
          font-weight: 700;
          color: var(--color-navy);
        }

        .input-icon-wrap {
          position: relative;
          display: flex;
          align-items: center;

          .field-icon {
            position: absolute;
            left: 14px;
            pointer-events: none;
          }

          input {
            width: 100%;
            padding-left: 40px;
          }
        }
      }

      .giant-pin-input {
        height: 48px;
        font-size: 16px;
        font-weight: 800;
        letter-spacing: 0.06em;
        text-transform: uppercase;
        color: var(--color-navy);
        border: 1.5px solid var(--color-border);
        border-radius: var(--radius-sm);
        background: #F8FAFC;
        transition: all 0.2s ease;

        &:focus {
          background: #FFFFFF;
          border-color: var(--color-navy);
          outline: none;
          box-shadow: 0 0 0 3px rgba(3, 36, 71, 0.12);
        }
      }

      .btn-full {
        width: 100%;
        margin-top: 6px;
        display: inline-flex;
        align-items: center;
        justify-content: center;
        gap: 8px;
      }
    }

    .modal-foot {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      margin-top: 20px;
      padding-top: 14px;
      border-top: 1px solid var(--color-border);
      font-size: 11px;
      color: var(--color-text-secondary);
    }

    @media (max-width: 480px) {
      .join-modal-card {
        padding: 24px 18px;
        border-radius: var(--radius-lg);
      }
    }
  `]
})
export class JoinModalComponent {
  public joinModalService = inject(JoinModalService);
  private quizPlayerModalService = inject(QuizPlayerModalService);
  private quizService = inject(QuizService);
  private authService = inject(AuthService);
  private liveSyncService = inject(LiveSyncService);
  private liveSessionService = inject(LiveSessionService);
  private joinCodeService = inject(JoinCodeService);

  code = signal('');
  nickname = signal('');
  email = signal('');
  isJoining = signal(false);
  codeError = signal('');
  nicknameError = signal('');
  emailError = signal('');

  constructor() {
    // À chaque ouverture : code déjà saisi sur la page d'accueil et identité du compte connecté
    effect(() => {
      if (this.joinModalService.isOpen()) {
        untracked(() => this.prepareForm());
      }
    });
  }

  private prepareForm(): void {
    const user = this.authService.currentUser();
    this.code.set(this.joinModalService.prefilledCode());
    if (user) {
      this.nickname.set(`${user.prenom || ''} ${user.nom || ''}`.trim() || this.nickname());
      this.email.set(user.email || this.email());
    }
    this.clearErrors();
  }

  private clearErrors(): void {
    this.codeError.set('');
    this.nicknameError.set('');
    this.emailError.set('');
  }

  close() {
    this.clearErrors();
    this.joinModalService.close();
  }

  async handleJoin() {
    this.clearErrors();
    const code = this.code().trim();
    const player = { nickname: this.nickname().trim(), email: this.email().trim() };

    if (!code) {
      this.codeError.set(JOIN_MESSAGES.empty);
    }
    if (!player.nickname) {
      this.nicknameError.set('Veuillez renseigner votre prénom ou un pseudo.');
    }
    // L'email est obligatoire : chaque participant reçoit son score et son rang par email
    if (!player.email) {
      this.emailError.set('Veuillez renseigner votre email pour recevoir vos résultats.');
    } else if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(player.email)) {
      this.emailError.set('Veuillez saisir une adresse email valide.');
    }
    if (this.codeError() || this.nicknameError() || this.emailError()) return;

    this.isJoining.set(true);
    try {
      const result = await this.joinCodeService.resolve(code);
      const error = this.joinCodeService.errorFor(result);
      if (error) {
        this.codeError.set(error);
        return;
      }
      if (result.kind === 'quiz') {
        // Code de partage d'un quiz individuel (hors Live) : le quiz s'ouvre directement
        this.close();
        this.quizPlayerModalService.open(result.quiz, player);
        return;
      }
      if (result.kind === 'live') {
        await this.joinLive(result.session, player);
      }
    } finally {
      this.isJoining.set(false);
    }
  }

  /**
   * Inscrit l'élève dans la session Live. Tant que l'enseignant n'a pas lancé le Live, l'élève attend
   * en salle d'attente : le quiz s'ouvre seulement au lancement. Arrivé après le lancement, il commence aussitôt.
   */
  private async joinLive(session: BackendLiveSession, player: { nickname: string; email: string }): Promise<void> {
    let joined: BackendLiveSession;
    try {
      joined = await this.liveSessionService.joinBackendLiveSession(session.id, player);
    } catch (err) {
      this.codeError.set(joinErrorMessage(err));
      return;
    }

    const quiz = await this.quizService.fetchQuizForLive(joined.quizId);
    if (!quiz) {
      this.codeError.set("Le Live existe, mais son quiz n'est plus disponible. Prévenez votre enseignant.");
      return;
    }

    const email = player.email.toLowerCase();
    const me = joined.players.find(p => (p.email || '').toLowerCase() === email)
      ?? joined.players.find(p => p.nickname === player.nickname);
    const playerId = me?.id || 'p-' + Date.now();

    this.close();
    if (joined.status === 'LOBBY') {
      this.liveSyncService.joinWaitingRoom(quiz, joined.pin, { id: playerId, ...player }, joined.id);
      return;
    }
    this.quizPlayerModalService.open(quiz, {
      ...player,
      live: { sessionId: joined.id, playerId, timePerQuestionSeconds: joined.timePerQuestionSeconds }
    });
  }
}

/** Message affiché quand l'inscription au Live est refusée par le serveur. */
function joinErrorMessage(err: unknown): string {
  if (err instanceof HttpErrorResponse) {
    if (err.status === 0 || err.status >= 500) return JOIN_MESSAGES.network;
    const message: string = (err as any).userFriendlyMessage || '';
    if (/termin/i.test(message)) return JOIN_MESSAGES.finished;
    if (err.status === 404) return JOIN_MESSAGES.notFound;
    if (message) return message;
  }
  return JOIN_MESSAGES.network;
}
