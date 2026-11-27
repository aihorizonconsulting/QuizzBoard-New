import { Component, OnDestroy, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../../core/services/auth.service';
import { RemedialService } from '../../../core/services/remedial.service';
import { apiErrorMessage } from '../../../core/services/toast.service';
import { RemedialChapter, RemedialPack } from '../../../core/models/remedial.model';
import { Quiz } from '../../../core/models/quiz.model';
import { markdownToHtml } from '../../../core/utils/markdown.util';
import { IconComponent } from '../../../shared/components/icon/icon.component';
import { QuizModalPlayerComponent } from '../../../shared/components/quiz-modal-player/quiz-modal-player.component';
import { CheckoutButtonComponent } from '../../../shared/components/checkout-button/checkout-button.component';

interface NotionSuggestion {
  label: string;
  value: string;
}

/**
 * Perfectionnement (Apprenant Plus) : sur une seule page, l'apprenant génère un cours sur un thème ou une
 * notion à revoir, le lit chapitre par chapitre et passe le quiz associé, avec son score et sa maîtrise.
 * Les parcours préparés automatiquement après un quiz réussi à moins de 70 % apparaissent au même endroit.
 */
@Component({
  selector: 'app-learner-remedial',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, IconComponent, QuizModalPlayerComponent, CheckoutButtonComponent],
  template: `
    <div class="remedial-page animate-fade-in">
      @if (!selected()) {
        <div class="page-header">
          <div>
            <h1 class="h1">Perfectionnement</h1>
            <p class="body-small">
              Générez un cours sur le thème de votre choix, lisez-le chapitre par chapitre puis vérifiez votre maîtrise
              avec son quiz. Après un quiz réussi à moins de 70 %, un parcours sur les notions manquées est aussi préparé ici.
            </p>
          </div>
          <span class="badge badge-primary count-badge">
            <app-icon name="trending-up" [size]="14" color="var(--color-navy)"></app-icon>
            <span>{{ packs().length }} parcours</span>
          </span>
        </div>

        <!-- GÉNÉRER UN COURS -->
        <section class="card generate-card">
          <div class="generate-head">
            <div class="generate-icon"><app-icon name="sparkles" [size]="20" color="var(--color-navy)"></app-icon></div>
            <div>
              <h2 class="h3 generate-title">Générer un cours</h2>
              <p class="body-small">Indiquez un thème ou une notion à revoir : l'IA prépare un cours en 3 chapitres et un quiz de 5 questions.</p>
            </div>
          </div>

          @if (!plus()) {
            <div class="upsell-inline">
              <app-icon name="lock" [size]="16" color="#92400E"></app-icon>
              <span>Réservé à l'abonnement Apprenant Plus (200 F / mois), qui donne aussi accès à vos parcours de remise à niveau et à vos certificats.</span>
              <app-checkout-button plan="LEARNER_PLUS">Découvrir Apprenant Plus</app-checkout-button>
            </div>
          } @else {
            <form class="generate-form" (ngSubmit)="generate()">
              <input
                type="text"
                class="input-field theme-input"
                name="theme"
                [ngModel]="theme()"
                (ngModelChange)="theme.set($event); themeError.set('')"
                [class.input-error]="themeError()"
                [disabled]="requesting() || quotaExhausted()"
                maxlength="600"
                placeholder="ex : les fractions, la photosynthèse, les jointures SQL">
              <button type="submit" class="btn btn-primary" [disabled]="requesting() || quotaExhausted()">
                @if (requesting()) {
                  <span class="spinner spinner-navy"></span>
                  <span>Préparation...</span>
                } @else {
                  <app-icon name="sparkles" [size]="14" color="var(--color-navy)"></app-icon>
                  <span>Générer un cours</span>
                }
              </button>
            </form>
            @if (themeError()) {
              <span class="field-error-msg">
                <app-icon name="alert" [size]="13" color="var(--color-danger)"></app-icon>
                <span>{{ themeError() }}</span>
              </span>
            }

            @if (suggestions().length) {
              <div class="suggestions">
                <span class="suggestions-label">Notions à revoir :</span>
                @for (s of suggestions(); track s.value) {
                  <button type="button" class="chip" (click)="useSuggestion(s)" [title]="s.value">{{ s.label }}</button>
                }
              </div>
            }

            @if (quota(); as q) {
              <p class="quota-line" [class.quota-empty]="q.remaining === 0">
                @if (q.remaining === 0) {
                  Vous avez demandé vos {{ q.limit }} cours de ce mois-ci : le quota sera renouvelé le 1er du mois prochain.
                } @else {
                  {{ q.used }} / {{ q.limit }} cours demandés ce mois-ci • encore {{ q.remaining }} disponible{{ q.remaining > 1 ? 's' : '' }}.
                }
              </p>
            }
          }
        </section>

        @if (!loaded()) {
          <div class="card empty-card"><p class="body-small">Chargement de vos parcours...</p></div>
        } @else if (packs().length === 0) {
          <div class="card empty-card">
            <div class="empty-icon"><app-icon name="book-open" [size]="26" color="var(--color-success)"></app-icon></div>
            <h3 class="h3">Aucun cours pour le moment</h3>
            <p class="body-small">Générez votre premier cours ci-dessus. Un parcours apparaît aussi ici automatiquement quand vous obtenez moins de 70 % à un quiz.</p>
            <a routerLink="/app/learner/classes" class="btn btn-outline btn-sm">Accéder à mes quiz de classe</a>
          </div>
        } @else {
          <div class="packs-grid">
            @for (pack of packs(); track pack.id) {
              <div class="pack-card card">
                <div class="pack-top">
                  <span class="status-pill" [ngClass]="statusClass(pack)">{{ statusLabel(pack) }}</span>
                  <span class="pack-date">{{ pack.updatedAt | date:'dd/MM/yyyy' }}</span>
                </div>
                <span class="origin-tag">{{ pack.origin === 'THEME' ? 'Cours à la demande' : 'Remise à niveau après un quiz' }}</span>
                <h3 class="pack-title">{{ pack.quizTitle }}</h3>
                <div class="pack-meta">
                  @if (pack.origin !== 'THEME') {
                    <span>Score au quiz : <strong>{{ pack.scorePercent | number:'1.0-0' }} %</strong> • {{ pack.missedCount }} notion{{ pack.missedCount > 1 ? 's' : '' }} à revoir</span>
                  }
                  @if (pack.status === 'READY' && !pack.locked && chapterTotal(pack) > 0) {
                    <span>Lecture : <strong>{{ readCount(pack) }} / {{ chapterTotal(pack) }}</strong> chapitre{{ chapterTotal(pack) > 1 ? 's' : '' }}</span>
                    <div class="progress-track"><div class="progress-fill" [style.width.%]="readPercent(pack)"></div></div>
                  }
                  @if (pack.bestPracticeScore !== null && pack.bestPracticeScore !== undefined) {
                    <span>Meilleur score au quiz : <strong>{{ pack.bestPracticeScore | number:'1.0-0' }} %</strong> ({{ pack.practiceAttempts }} essai{{ pack.practiceAttempts > 1 ? 's' : '' }})</span>
                  }
                </div>

                <div class="pack-actions">
                  @if (pack.locked) {
                    <app-checkout-button plan="LEARNER_PLUS" btnClass="btn btn-outline btn-sm btn-full">
                      <app-icon name="lock" [size]="13"></app-icon>
                      <span>Débloquer avec Apprenant Plus</span>
                    </app-checkout-button>
                  } @else if (pack.status === 'READY') {
                    <button type="button" class="btn btn-primary btn-sm" (click)="open(pack)">
                      <app-icon name="book-open" [size]="13" color="var(--color-navy)"></app-icon>
                      <span>{{ readCount(pack) > 0 ? 'Continuer la lecture' : 'Lire le cours' }}</span>
                    </button>
                    <button type="button" class="btn btn-outline btn-sm" (click)="practice(pack)">
                      <app-icon name="play" [size]="13"></app-icon>
                      <span>Passer le quiz</span>
                    </button>
                  } @else if (pack.status === 'FAILED') {
                    <p class="failure-text">{{ pack.failureReason || "L'IA n'a pas pu préparer ce parcours." }}</p>
                    <button type="button" class="btn btn-outline btn-sm btn-full" (click)="retry(pack)">
                      <app-icon name="refresh-cw" [size]="13"></app-icon>
                      <span>Relancer la préparation</span>
                    </button>
                  } @else {
                    <span class="preparing-text">
                      <span class="spinner"></span>
                      Préparation par l'IA en cours (environ 30 secondes)...
                    </span>
                  }
                </div>
              </div>
            }
          </div>
        }
      } @else {
        @if (selected(); as pack) {
          <div class="detail-view">
            <button type="button" class="btn btn-outline btn-sm btn-back" (click)="closeCourse()">
              <app-icon name="arrow-left" [size]="13"></app-icon>
              <span>Retour au perfectionnement</span>
            </button>

            <div class="detail-head card">
              <div class="detail-intro">
                <span class="badge badge-primary">{{ pack.origin === 'THEME' ? 'COURS À LA DEMANDE' : 'REMISE À NIVEAU' }}</span>
                <h1 class="h2 detail-title">{{ pack.quizTitle }}</h1>
                <p class="body-small">
                  @if (pack.origin !== 'THEME') { Score au quiz : {{ pack.scorePercent | number:'1.0-0' }} % • }
                  {{ chapters().length }} chapitre{{ chapters().length > 1 ? 's' : '' }} • {{ pack.content?.questions?.length || 0 }} question{{ (pack.content?.questions?.length || 0) > 1 ? 's' : '' }} au quiz
                </p>
                <div class="progress-row">
                  <div class="progress-track"><div class="progress-fill" [style.width.%]="readPercent(pack)"></div></div>
                  <span class="progress-label">{{ readCount(pack) }} / {{ chapters().length }} lu{{ readCount(pack) > 1 ? 's' : '' }}</span>
                </div>
              </div>

              <div class="mastery-box" [class.is-mastered]="pack.mastered">
                <span class="mastery-title">{{ pack.mastered ? 'Notion maîtrisée ✓' : 'Maîtrise : objectif 70 %' }}</span>
                @if (pack.practiceAttempts > 0) {
                  <span>Meilleur score : <strong>{{ pack.bestPracticeScore | number:'1.0-0' }} %</strong></span>
                  <span>Dernier essai : {{ pack.lastPracticeScore ?? pack.bestPracticeScore | number:'1.0-0' }} % • {{ pack.practiceAttempts }} essai{{ pack.practiceAttempts > 1 ? 's' : '' }}</span>
                } @else {
                  <span>Quiz pas encore passé.</span>
                }
                <button type="button" class="btn btn-primary btn-sm" (click)="practice(pack)">
                  <app-icon name="play" [size]="13" color="var(--color-navy)"></app-icon>
                  <span>{{ pack.practiceAttempts > 0 ? 'Repasser le quiz' : 'Passer le quiz' }}</span>
                </button>
              </div>
            </div>

            @if (pack.missedNotions.length) {
              <div class="card notions-card">
                <h3 class="h3">Ce que vous avez manqué</h3>
                <ul>
                  @for (notion of pack.missedNotions; track $index) {
                    <li>{{ notion }}</li>
                  }
                </ul>
              </div>
            }

            @if (chapters().length) {
              <div class="reader">
                <nav class="chapter-nav" aria-label="Chapitres du cours">
                  @for (chapter of chapters(); track chapter.order; let i = $index) {
                    <button type="button" class="chapter-step" [class.active]="i === chapterIndex()" [class.read]="isRead(pack, chapter)" (click)="goTo(i)">
                      <span class="step-num">
                        @if (isRead(pack, chapter)) {
                          <app-icon name="check" [size]="12" color="#FFFFFF"></app-icon>
                        } @else {
                          {{ chapter.order }}
                        }
                      </span>
                      <span class="step-title">{{ chapter.title }}</span>
                    </button>
                  }
                </nav>

                @if (currentChapter(); as chapter) {
                  <article class="card chapter-card">
                    <span class="chapter-tag">Chapitre {{ chapter.order }} / {{ chapters().length }} • {{ chapter.estimatedMinutes }} min</span>
                    <h2 class="chapter-title">{{ chapter.title }}</h2>
                    @if (chapter.summary) {
                      <p class="chapter-summary">{{ chapter.summary }}</p>
                    }
                    <div class="chapter-body" [innerHTML]="html(chapter.content)"></div>

                    <div class="chapter-actions">
                      <button type="button" class="btn btn-outline btn-sm" [disabled]="chapterIndex() === 0" (click)="goTo(chapterIndex() - 1)">
                        <app-icon name="arrow-left" [size]="13"></app-icon>
                        <span>Chapitre précédent</span>
                      </button>
                      @if (chapterIndex() < chapters().length - 1) {
                        <button type="button" class="btn btn-primary btn-sm" (click)="next()">
                          <span>J'ai lu ce chapitre, suivant</span>
                          <app-icon name="arrow-right" [size]="13" color="var(--color-navy)"></app-icon>
                        </button>
                      } @else {
                        <button type="button" class="btn btn-primary btn-sm" (click)="finishReading()">
                          <app-icon name="play" [size]="13" color="var(--color-navy)"></app-icon>
                          <span>Terminer et passer le quiz</span>
                        </button>
                      }
                    </div>
                  </article>
                }
              </div>
            }
          </div>
        }
      }

      @if (practiceQuiz(); as quiz) {
        <app-quiz-modal-player
          [quiz]="quiz"
          [practice]="true"
          (practiceFinished)="onPracticeFinished($event)"
          (closed)="practiceQuiz.set(null)">
        </app-quiz-modal-player>
      }
    </div>
  `,
  styles: [`
    .remedial-page { display: flex; flex-direction: column; gap: 22px; }
    .page-header { display: flex; justify-content: space-between; align-items: flex-start; gap: 16px; flex-wrap: wrap; }
    .page-header p { max-width: 760px; }
    .count-badge { display: inline-flex; align-items: center; gap: 6px; padding: 6px 14px; font-size: 13px; font-weight: 800; }

    .generate-card { padding: 20px 22px; display: flex; flex-direction: column; gap: 12px; }
    .generate-head { display: flex; gap: 14px; align-items: flex-start; }
    .generate-icon { width: 42px; height: 42px; flex-shrink: 0; border-radius: 12px; background: var(--color-primary-light); display: flex; align-items: center; justify-content: center; }
    .generate-title { margin: 0 0 2px 0; font-size: 16px; }
    .generate-form { display: flex; gap: 10px; flex-wrap: wrap; }
    .theme-input { flex: 1; min-width: 220px; }
    .suggestions { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; }
    .suggestions-label { font-size: 12px; font-weight: 700; color: var(--color-text-secondary); }
    .chip {
      max-width: 100%; border: 1px solid var(--color-border); background: #F8FAFC; color: var(--color-navy);
      font-size: 12px; padding: 4px 10px; border-radius: 999px; cursor: pointer; text-align: left;
      overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    }
    .chip:hover { border-color: var(--color-navy); background: #FFFFFF; }
    .quota-line { font-size: 12px; color: var(--color-text-secondary); margin: 0; }
    .quota-line.quota-empty { color: #92400E; font-weight: 700; }
    .upsell-inline {
      display: flex; align-items: center; gap: 12px; flex-wrap: wrap; padding: 12px 14px;
      background: #FFFBEB; border: 1px solid #FCD34D; border-radius: 10px; font-size: 13px; color: #78350F;
    }
    .upsell-inline span { flex: 1; min-width: 200px; }

    .empty-card { padding: 36px; display: flex; flex-direction: column; align-items: center; gap: 10px; text-align: center; }
    .empty-icon { width: 56px; height: 56px; border-radius: 50%; background: rgba(16, 185, 129, 0.1); display: flex; align-items: center; justify-content: center; }

    .packs-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(280px, 1fr)); gap: 16px; }
    .pack-card { padding: 18px; display: flex; flex-direction: column; gap: 8px; }
    .pack-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
    .pack-date { font-size: 11.5px; color: var(--color-text-secondary); }
    .origin-tag { font-size: 11px; font-weight: 700; color: var(--color-text-secondary); text-transform: uppercase; letter-spacing: 0.03em; }
    .pack-title { font-size: 16px; font-weight: 800; color: var(--color-navy); margin: 0; overflow-wrap: anywhere; }
    .pack-meta { display: flex; flex-direction: column; gap: 4px; font-size: 12.5px; color: var(--color-text-secondary); }
    .pack-actions { display: flex; gap: 8px; flex-wrap: wrap; margin-top: auto; padding-top: 6px; }
    .btn-full { width: 100%; justify-content: center; }

    .progress-track { height: 6px; border-radius: 999px; background: #E2E8F0; overflow: hidden; flex: 1; }
    .progress-fill { height: 100%; background: var(--color-success, #10B981); border-radius: 999px; transition: width 0.3s ease; }

    .status-pill { font-size: 11px; font-weight: 800; padding: 3px 10px; border-radius: 999px; }
    .status-pill.st-ready { background: #DCFCE7; color: #166534; }
    .status-pill.st-mastered { background: #DBEAFE; color: #1E40AF; }
    .status-pill.st-preparing { background: #FEF3C7; color: #92400E; }
    .status-pill.st-failed { background: #FEE2E2; color: #991B1B; }
    .status-pill.st-locked { background: #F1F5F9; color: #475569; }

    .failure-text { font-size: 12px; color: #991B1B; margin: 0; }
    .preparing-text { display: inline-flex; align-items: center; gap: 8px; font-size: 12.5px; color: #92400E; }
    .spinner { width: 14px; height: 14px; border: 2px solid #FCD34D; border-top-color: #92400E; border-radius: 50%; animation: spin 0.8s linear infinite; display: inline-block; }
    .spinner-navy { border-color: rgba(3, 36, 71, 0.25); border-top-color: var(--color-navy); }
    @keyframes spin { to { transform: rotate(360deg); } }

    .detail-view { display: flex; flex-direction: column; gap: 16px; }
    .btn-back { align-self: flex-start; }
    .detail-head { padding: 20px; display: flex; justify-content: space-between; align-items: stretch; gap: 16px; flex-wrap: wrap; }
    .detail-intro { flex: 1; min-width: 240px; display: flex; flex-direction: column; gap: 4px; }
    .detail-intro .badge { align-self: flex-start; }
    .detail-title { margin: 8px 0 2px 0; overflow-wrap: anywhere; }
    .progress-row { display: flex; align-items: center; gap: 10px; margin-top: 6px; }
    .progress-label { font-size: 12px; font-weight: 700; color: var(--color-text-secondary); white-space: nowrap; }
    .mastery-box {
      min-width: 220px; padding: 14px 16px; border-radius: 12px; background: #F8FAFC; border: 1px solid var(--color-border);
      display: flex; flex-direction: column; gap: 4px; font-size: 12.5px; color: var(--color-text-secondary);
    }
    .mastery-box .btn { margin-top: 6px; align-self: flex-start; }
    .mastery-box.is-mastered { background: #EFF6FF; border-color: #93C5FD; }
    .mastery-title { font-size: 13.5px; font-weight: 800; color: var(--color-navy); }
    .notions-card { padding: 18px 20px; }
    .notions-card ul { margin: 8px 0 0 0; padding-left: 18px; font-size: 13px; color: var(--color-text-secondary); display: flex; flex-direction: column; gap: 4px; }

    .reader { display: grid; grid-template-columns: 240px 1fr; gap: 16px; align-items: start; }
    .chapter-nav { display: flex; flex-direction: column; gap: 6px; position: sticky; top: 16px; }
    .chapter-step {
      display: flex; align-items: center; gap: 10px; padding: 10px 12px; border-radius: 10px; cursor: pointer;
      border: 1px solid var(--color-border); background: #FFFFFF; text-align: left; font-size: 12.5px; color: var(--color-navy);
    }
    .chapter-step.active { border-color: var(--color-navy); box-shadow: 0 0 0 2px rgba(3, 36, 71, 0.1); font-weight: 700; }
    .step-num {
      width: 22px; height: 22px; flex-shrink: 0; border-radius: 50%; background: #E2E8F0; color: var(--color-navy);
      font-size: 11px; font-weight: 800; display: flex; align-items: center; justify-content: center;
    }
    .chapter-step.read .step-num { background: var(--color-success, #10B981); }
    .step-title { overflow: hidden; text-overflow: ellipsis; display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; }
    .chapter-card { padding: 22px 24px; min-width: 0; }
    .chapter-tag { font-size: 11px; font-weight: 800; color: var(--color-text-secondary); text-transform: uppercase; letter-spacing: 0.04em; }
    .chapter-title { font-size: 19px; font-weight: 800; color: var(--color-navy); margin: 6px 0; }
    .chapter-summary { font-size: 13.5px; color: var(--color-text-secondary); border-left: 3px solid var(--color-primary); padding-left: 10px; margin: 0 0 12px 0; }
    .chapter-body { font-size: 14px; line-height: 1.65; color: var(--color-text-primary, #0F172A); overflow-wrap: anywhere; }
    .chapter-body ::ng-deep h3, .chapter-body ::ng-deep h4, .chapter-body ::ng-deep h5 { color: var(--color-navy); margin: 14px 0 6px 0; }
    .chapter-body ::ng-deep code { background: #F1F5F9; padding: 1px 5px; border-radius: 4px; font-size: 12.5px; }
    .chapter-body ::ng-deep .md-code { background: #0F172A; color: #E2E8F0; padding: 12px 14px; border-radius: 8px; overflow-x: auto; }
    .chapter-body ::ng-deep .md-code code { background: transparent; color: inherit; padding: 0; }
    .chapter-body ::ng-deep ul, .chapter-body ::ng-deep ol { padding-left: 20px; }
    .chapter-actions { display: flex; justify-content: space-between; gap: 10px; flex-wrap: wrap; margin-top: 18px; padding-top: 14px; border-top: 1px solid var(--color-border); }

    @media (max-width: 860px) {
      .reader { grid-template-columns: 1fr; }
      .chapter-nav { position: static; flex-direction: row; overflow-x: auto; padding-bottom: 4px; }
      .chapter-step { min-width: 170px; }
      .chapter-card { padding: 18px 16px; }
    }
    @media (max-width: 480px) {
      .generate-form .btn { width: 100%; justify-content: center; }
      .chapter-actions .btn { width: 100%; justify-content: center; }
      .mastery-box { width: 100%; }
    }
  `]
})
export class RemedialComponent implements OnDestroy {
  private authService = inject(AuthService);
  private remedialService = inject(RemedialService);

  packs = this.remedialService.getPacks();
  loaded = this.remedialService.isLoaded();
  quota = this.remedialService.getQuota();
  plus = this.authService.hasLearnerPlus;

  selected = signal<RemedialPack | null>(null);
  chapterIndex = signal(0);
  practiceQuiz = signal<Quiz | null>(null);
  theme = signal('');
  themeError = signal('');
  requesting = signal(false);

  chapters = computed<RemedialChapter[]>(() => this.selected()?.content?.chapters ?? []);
  currentChapter = computed<RemedialChapter | null>(() => this.chapters()[this.chapterIndex()] ?? null);
  quotaExhausted = computed(() => this.quota()?.remaining === 0);

  /** Notions manquées aux quiz, proposées comme thème de cours (6 au plus, sans doublon). */
  suggestions = computed<NotionSuggestion[]>(() => {
    const seen = new Set<string>();
    const list: NotionSuggestion[] = [];
    for (const pack of this.packs()) {
      if (pack.origin === 'THEME') continue;
      for (const notion of pack.missedNotions || []) {
        const label = shortNotion(notion);
        const key = label.toLowerCase();
        if (!label || seen.has(key)) continue;
        seen.add(key);
        list.push({ label, value: notion });
        if (list.length >= 6) return list;
      }
    }
    return list;
  });

  private practicedPackId: string | null = null;
  private pollTimer: ReturnType<typeof setInterval> | null = null;
  private preparing = computed(() => this.plus() && this.packs().some(p => p.status === 'PENDING' || p.status === 'GENERATING'));

  constructor() {
    this.refresh();
    this.remedialService.loadQuota();
  }

  ngOnDestroy(): void {
    this.stopPolling();
  }

  /** Recharge la liste ; tant qu'un parcours est en préparation, elle est relue toutes les 5 secondes. */
  private async refresh(): Promise<void> {
    await this.remedialService.loadMine();
    if (this.preparing() && !this.pollTimer) {
      this.pollTimer = setInterval(async () => {
        await this.remedialService.loadMine();
        if (!this.preparing()) this.stopPolling();
      }, 5000);
    }
  }

  private stopPolling(): void {
    if (this.pollTimer) {
      clearInterval(this.pollTimer);
      this.pollTimer = null;
    }
  }

  async generate(): Promise<void> {
    const theme = this.theme().trim();
    if (theme.length < 3) {
      this.themeError.set('Précisez le thème ou la notion à revoir (au moins 3 caractères).');
      return;
    }
    this.requesting.set(true);
    try {
      await this.remedialService.requestCourse(theme);
      this.theme.set('');
      await this.refresh();
    } catch (err) {
      this.themeError.set(apiErrorMessage(err, "Le cours n'a pas pu être demandé. Réessayez dans quelques instants."));
    } finally {
      this.requesting.set(false);
    }
  }

  useSuggestion(suggestion: NotionSuggestion): void {
    this.theme.set(suggestion.value);
    this.themeError.set('');
  }

  statusLabel(pack: RemedialPack): string {
    if (pack.locked) return 'Apprenant Plus';
    if (pack.status === 'READY') return pack.mastered ? 'Maîtrisé ✓' : 'Prêt';
    if (pack.status === 'FAILED') return 'À relancer';
    return 'En préparation';
  }

  statusClass(pack: RemedialPack): string {
    if (pack.locked) return 'st-locked';
    if (pack.status === 'READY') return pack.mastered ? 'st-mastered' : 'st-ready';
    if (pack.status === 'FAILED') return 'st-failed';
    return 'st-preparing';
  }

  chapterTotal(pack: RemedialPack): number {
    return pack.content?.chapters?.length ?? 0;
  }

  readCount(pack: RemedialPack): number {
    const orders = new Set((pack.content?.chapters ?? []).map(c => c.order));
    return (pack.readChapters ?? []).filter(order => orders.has(order)).length;
  }

  readPercent(pack: RemedialPack): number {
    const total = this.chapterTotal(pack);
    return total ? Math.round(this.readCount(pack) * 100 / total) : 0;
  }

  isRead(pack: RemedialPack, chapter: RemedialChapter): boolean {
    return (pack.readChapters ?? []).includes(chapter.order);
  }

  /** Ouvre le cours au premier chapitre non lu. */
  async open(pack: RemedialPack): Promise<void> {
    const full = await this.remedialService.getPack(pack.id);
    if (!full) return;
    const chapters = full.content?.chapters ?? [];
    const firstUnread = chapters.findIndex(c => !(full.readChapters ?? []).includes(c.order));
    this.chapterIndex.set(firstUnread >= 0 ? firstUnread : 0);
    this.selected.set(full);
    scrollToTop();
  }

  closeCourse(): void {
    this.selected.set(null);
    scrollToTop();
  }

  goTo(index: number): void {
    if (index < 0 || index >= this.chapters().length) return;
    this.chapterIndex.set(index);
    scrollToTop();
  }

  async next(): Promise<void> {
    await this.markCurrentRead();
    this.goTo(this.chapterIndex() + 1);
  }

  async finishReading(): Promise<void> {
    await this.markCurrentRead();
    const pack = this.selected();
    if (pack) await this.practice(pack);
  }

  private async markCurrentRead(): Promise<void> {
    const pack = this.selected();
    const chapter = this.currentChapter();
    if (!pack || !chapter || this.isRead(pack, chapter)) return;
    const updated = await this.remedialService.markChapterRead(pack.id, chapter.order);
    if (updated && this.selected()?.id === updated.id) {
      this.selected.set({ ...this.selected()!, ...updated });
    }
  }

  async practice(pack: RemedialPack): Promise<void> {
    const full = pack.content ? pack : await this.remedialService.getPack(pack.id);
    const questions = full?.content?.questions ?? [];
    if (!full || questions.length === 0) return;
    this.practicedPackId = full.id;
    const now = new Date().toISOString();
    this.practiceQuiz.set({
      id: 'remedial-' + full.id,
      title: 'Quiz : ' + full.quizTitle,
      description: 'Quiz d\'entraînement du cours de perfectionnement',
      category: 'Perfectionnement',
      difficulty: 'MEDIUM',
      status: 'PUBLISHED',
      creatorId: '',
      creatorName: 'QuizzBoard',
      shareCode: '',
      questionsCount: questions.length,
      participationsCount: 0,
      averageScorePercent: 0,
      createdAt: now,
      updatedAt: now,
      questions
    } as Quiz);
  }

  async onPracticeFinished(percentage: number): Promise<void> {
    if (!this.practicedPackId) return;
    const updated = await this.remedialService.recordPractice(this.practicedPackId, percentage);
    const current = this.selected();
    if (updated && current && current.id === updated.id) {
      this.selected.set({ ...current, ...updated });
    }
  }

  async retry(pack: RemedialPack): Promise<void> {
    await this.remedialService.regenerate(pack.id);
    await this.refresh();
  }

  html(content: string): string {
    return markdownToHtml(content);
  }
}

/** Libellé court d'une notion manquée : l'énoncé de la question, sans la bonne réponse. */
function shortNotion(notion: string): string {
  const question = (notion || '').split(' — Bonne réponse')[0].trim();
  return question.length > 70 ? question.slice(0, 67).trimEnd() + '…' : question;
}

function scrollToTop(): void {
  if (typeof window !== 'undefined') {
    window.scrollTo({ top: 0, behavior: 'smooth' });
  }
}
