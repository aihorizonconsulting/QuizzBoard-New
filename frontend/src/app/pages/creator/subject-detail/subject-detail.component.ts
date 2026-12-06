import { Component, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { HttpErrorResponse } from '@angular/common/http';
import { PedagogyService } from '../../../core/services/pedagogy.service';
import { QuizService } from '../../../core/services/quiz.service';
import { CourseService } from '../../../core/services/course.service';
import { LiveSessionService } from '../../../core/services/live-session.service';
import { AuthService } from '../../../core/services/auth.service';
import { ConfirmDialogService } from '../../../core/services/confirm-dialog.service';
import { ToastService, apiErrorMessage } from '../../../core/services/toast.service';
import { SubjectCourse, SubjectDetail, SubjectQuiz } from '../../../core/models/pedagogy.model';
import { IconComponent } from '../../../shared/components/icon/icon.component';

/**
 * Matière d'une classe, pour l'enseignant affecté ou le propriétaire de la classe : quiz et cours rattachés
 * (proposés aux élèves de la classe), lancement des Live et résultats des élèves sur les quiz de la matière.
 */
@Component({
  selector: 'app-subject-detail',
  standalone: true,
  imports: [CommonModule, RouterLink, IconComponent],
  template: `
    <div class="subject-page animate-fade-in">
      <a class="back-link" [routerLink]="backLink()">
        <app-icon name="arrow-left" [size]="15"></app-icon>
        <span>{{ backLabel() }}</span>
      </a>

      @if (loading()) {
        <div class="card state"><span class="btn-spinner dark"></span><span>Chargement de la matière…</span></div>
      } @else if (forbidden()) {
        <div class="empty-state-box">
          <div class="empty-icon-wrap"><app-icon name="lock" [size]="26" color="var(--color-text-secondary)"></app-icon></div>
          <h2 class="h3">Accès à cette matière impossible</h2>
          <p class="body-small">{{ error() }}</p>
          <a routerLink="/app/mes-matieres" class="btn btn-primary btn-sm">Voir mes matières</a>
        </div>
      } @else if (error()) {
        <div class="card state error">
          <app-icon name="alert" [size]="16" color="var(--color-danger)"></app-icon>
          <span>{{ error() }}</span>
          <button type="button" class="btn btn-outline btn-sm" (click)="reload()">Réessayer</button>
        </div>
      } @else if (detail(); as d) {
        <header class="card hero">
          <div class="hero-badges">
            <span class="badge badge-navy">{{ d.unitCode ? d.unitCode + ' · ' : '' }}{{ d.unitTitle }}</span>
            @if (d.canManage) {
              <span class="badge badge-success">Propriétaire de la classe</span>
            } @else {
              <span class="badge badge-primary">Enseignant affecté</span>
            }
          </div>
          <h1 class="h1 hero-title">{{ d.subject.title }}</h1>
          <p class="hero-meta">
            Classe <strong>{{ d.className }}</strong> ({{ d.classCode }}) · {{ d.promotionLabel || 'Sans promotion' }} · Responsable : {{ d.ownerName }}
          </p>
          <div class="teachers">
            <span class="teachers-label">Enseignants :</span>
            @for (t of d.subject.teachers; track t.email) {
              <span class="teacher-chip" [class.pending]="!t.registered">{{ t.name }}</span>
            } @empty {
              <span class="muted">aucun enseignant affecté</span>
            }
          </div>
          <div class="stats">
            <div class="stat"><strong>{{ d.students.length }}</strong><span>élève{{ d.students.length > 1 ? 's' : '' }}</span></div>
            <div class="stat"><strong>{{ d.quizzes.length }}</strong><span>quiz</span></div>
            <div class="stat"><strong>{{ d.courses.length }}</strong><span>cours</span></div>
            <div class="stat"><strong>{{ classAverage() === null ? '—' : classAverage() + ' %' }}</strong><span>moyenne aux quiz</span></div>
            <div class="stat"><strong>{{ d.subject.hours ?? 0 }} h</strong><span>coef. {{ d.subject.coefficient ?? 1 }}</span></div>
          </div>
        </header>

        <!-- QUIZ -->
        <section class="card block">
          <div class="block-head">
            <div>
              <h2 class="h3">Quiz de la matière</h2>
              <p class="body-small">Les quiz rattachés sont proposés aux élèves de la classe.</p>
            </div>
            <button type="button" class="btn btn-primary btn-sm" (click)="picker.set('quiz')">
              <app-icon name="plus" [size]="14" color="var(--color-navy)"></app-icon><span>Rattacher un quiz</span>
            </button>
          </div>
          @if (!d.canLaunchLive) {
            <p class="note">Live indisponible : la promotion de cette classe n'est pas en cours.</p>
          }
          <ul class="items">
            @for (q of d.quizzes; track q.id) {
              <li class="item">
                <div class="item-main">
                  <strong>{{ q.title }}</strong>
                  <span>{{ q.questionsCount }} question{{ q.questionsCount > 1 ? 's' : '' }} · {{ q.participationsCount }} participation{{ q.participationsCount > 1 ? 's' : '' }}
                    · moyenne {{ q.averageScorePercent | number:'1.0-1' }} %{{ q.mine ? '' : ' · par ' + q.creatorName }}</span>
                </div>
                <div class="item-actions">
                  @if (d.canLaunchLive) {
                    <button type="button" class="btn btn-primary btn-sm" [disabled]="launching() !== null" (click)="launchLive(q)">
                      <app-icon name="play" [size]="13" color="var(--color-navy)"></app-icon>
                      <span>{{ launching() === q.id ? 'Lancement…' : 'Lancer en Live' }}</span>
                    </button>
                  }
                  <button type="button" class="btn btn-outline btn-sm" [disabled]="busy()" (click)="detachQuiz(q)">Retirer</button>
                </div>
              </li>
            } @empty {
              <li class="item-empty">Aucun quiz rattaché à cette matière pour l'instant.</li>
            }
          </ul>
        </section>

        <!-- COURS -->
        <section class="card block">
          <div class="block-head">
            <div>
              <h2 class="h3">Cours de la matière</h2>
              <p class="body-small">Les cours rattachés apparaissent dans l'espace des élèves de la classe.</p>
            </div>
            <button type="button" class="btn btn-primary btn-sm" (click)="picker.set('course')">
              <app-icon name="plus" [size]="14" color="var(--color-navy)"></app-icon><span>Rattacher un cours</span>
            </button>
          </div>
          <ul class="items">
            @for (c of d.courses; track c.id) {
              <li class="item">
                <div class="item-main">
                  <strong>{{ c.title }}</strong>
                  <span>{{ c.chaptersCount }} chapitre{{ c.chaptersCount > 1 ? 's' : '' }}{{ c.mine ? '' : ' · par ' + c.creatorName }}</span>
                </div>
                <div class="item-actions">
                  <a class="btn btn-outline btn-sm" [routerLink]="['/app/courses', c.id]">Ouvrir</a>
                  <button type="button" class="btn btn-outline btn-sm" [disabled]="busy()" (click)="detachCourse(c)">Retirer</button>
                </div>
              </li>
            } @empty {
              <li class="item-empty">Aucun cours rattaché à cette matière pour l'instant.</li>
            }
          </ul>
        </section>

        <!-- ÉLÈVES -->
        <section class="card block">
          <div class="block-head">
            <div>
              <h2 class="h3">Élèves et résultats</h2>
              <p class="body-small">Meilleur score de chaque élève sur les quiz de la matière.</p>
            </div>
          </div>
          @if (d.students.length === 0) {
            <p class="item-empty">Aucun élève n'est encore inscrit dans la classe.</p>
          } @else {
            <div class="table-wrap">
              <table class="results">
                <thead>
                  <tr><th>Élève</th><th>Quiz joués</th><th>Moyenne</th></tr>
                </thead>
                <tbody>
                  @for (s of d.students; track s.id) {
                    <tr>
                      <td>
                        <div class="student"><strong>{{ s.prenom }} {{ s.nom }}</strong><span>{{ s.email }}</span></div>
                      </td>
                      <td>{{ s.quizzesCompletedCount }} / {{ s.quizzesCount }}</td>
                      <td>
                        @if (s.quizzesCompletedCount > 0) {
                          <div class="score">
                            <div class="progress-bar"><div class="progress-fill" [style.width.%]="s.averageScorePercent"></div></div>
                            <span>{{ s.averageScorePercent | number:'1.0-1' }} %</span>
                          </div>
                        } @else {
                          <span class="muted">—</span>
                        }
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          }
        </section>
      }
    </div>

    <!-- CHOIX D'UN QUIZ OU D'UN COURS -->
    @if (picker(); as kind) {
      <div class="modal-backdrop" (click)="picker.set(null)">
        <div class="dialog card" (click)="$event.stopPropagation()">
          <div class="dialog-head">
            <h3 class="h3">{{ kind === 'quiz' ? 'Rattacher un de vos quiz' : 'Rattacher un de vos cours' }}</h3>
            <button type="button" class="icon-btn" title="Fermer" (click)="picker.set(null)"><app-icon name="x" [size]="16"></app-icon></button>
          </div>
          <ul class="items">
            @if (kind === 'quiz') {
              @for (q of availableQuizzes(); track q.id) {
                <li class="item">
                  <div class="item-main"><strong>{{ q.title }}</strong><span>{{ q.questionsCount || q.questions?.length || 0 }} questions</span></div>
                  <button type="button" class="btn btn-primary btn-sm" [disabled]="busy()" (click)="attachQuiz(q.id)">Rattacher</button>
                </li>
              } @empty {
                <li class="item-empty">Aucun autre quiz disponible. <a routerLink="/app/quizzes/create" (click)="picker.set(null)">Créer un quiz</a></li>
              }
            } @else {
              @for (c of availableCourses(); track c.id) {
                <li class="item">
                  <div class="item-main"><strong>{{ c.title }}</strong><span>{{ c.category }}</span></div>
                  <button type="button" class="btn btn-primary btn-sm" [disabled]="busy()" (click)="attachCourse(c.id)">Rattacher</button>
                </li>
              } @empty {
                <li class="item-empty">Aucun autre cours disponible. <a routerLink="/app/courses" (click)="picker.set(null)">Créer un cours</a></li>
              }
            }
          </ul>
        </div>
      </div>
    }
  `,
  styles: [`
    .subject-page { display: flex; flex-direction: column; gap: 16px; max-width: 1100px; margin: 0 auto; }
    .empty-state-box .h3 { margin: 0 0 6px; }
    .empty-state-box p { margin: 0 0 16px; }
    .back-link { display: inline-flex; align-items: center; gap: 6px; color: var(--color-navy); font-weight: 700; font-size: 13px; text-decoration: none; align-self: flex-start; }
    .state { display: flex; align-items: center; gap: 10px; padding: 18px; flex-wrap: wrap; font-size: 14px; }
    .state.error { color: var(--color-danger); }
    .btn-spinner.dark { border-color: rgba(3, 36, 71, 0.2); border-top-color: var(--color-navy); }
    .hero { padding: 22px; display: flex; flex-direction: column; gap: 10px; }
    .hero-badges { display: flex; gap: 8px; flex-wrap: wrap; }
    .hero-title { margin: 0; }
    .hero-meta { margin: 0; color: var(--color-text-secondary); font-size: 13.5px; }
    .teachers { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; font-size: 13px; }
    .teachers-label { font-weight: 700; color: var(--color-navy); }
    .teacher-chip { padding: 3px 10px; border-radius: var(--radius-full); background: var(--color-navy-light); color: var(--color-navy); font-size: 12px; }
    .teacher-chip.pending { background: var(--color-warning-light); color: #92400E; }
    .muted { color: var(--color-text-secondary); }
    .stats { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; margin-top: 4px; }
    .stat { background: var(--color-background); border: 1px solid var(--color-border); border-radius: var(--radius-md); padding: 10px 12px; display: flex; flex-direction: column; gap: 2px; }
    .stat strong { font-size: 18px; color: var(--color-navy); }
    .stat span { font-size: 12px; color: var(--color-text-secondary); }
    .block { padding: 18px 20px; display: flex; flex-direction: column; gap: 12px; }
    .block-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
    .block-head .h3 { margin: 0 0 2px; font-size: 16px; }
    .note { margin: 0; font-size: 12.5px; color: #B45309; }
    .items { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
    .item { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 12px 14px; border: 1px solid var(--color-border); border-radius: var(--radius-md); flex-wrap: wrap; }
    .item-main { display: flex; flex-direction: column; gap: 3px; min-width: 0; flex: 1 1 240px; }
    .item-main strong { color: var(--color-navy); font-size: 14px; }
    .item-main span { color: var(--color-text-secondary); font-size: 12.5px; }
    .item-actions { display: flex; gap: 8px; flex-wrap: wrap; }
    .item-empty { font-size: 13px; color: var(--color-text-secondary); padding: 6px 2px; }
    .item-empty a { color: var(--color-navy); font-weight: 700; }
    .table-wrap { overflow-x: auto; }
    .results { width: 100%; border-collapse: collapse; font-size: 13px; min-width: 460px; }
    .results th { text-align: left; font-size: 12px; color: var(--color-text-secondary); font-weight: 700; padding: 8px 10px; border-bottom: 1px solid var(--color-border); }
    .results td { padding: 10px; border-bottom: 1px solid var(--color-border); vertical-align: middle; }
    .student { display: flex; flex-direction: column; gap: 2px; }
    .student strong { color: var(--color-navy); }
    .student span { color: var(--color-text-secondary); font-size: 12px; }
    .score { display: flex; align-items: center; gap: 8px; min-width: 150px; }
    .score .progress-bar { flex: 1; }
    .dialog { width: 100%; max-width: 520px; padding: 20px; display: flex; flex-direction: column; gap: 12px; max-height: 85vh; overflow-y: auto; }
    .dialog-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; }
    .dialog-head .h3 { margin: 0; }
    .icon-btn { width: 30px; height: 30px; border-radius: var(--radius-sm); border: 1px solid var(--color-border); background: #fff; display: inline-flex; align-items: center; justify-content: center; cursor: pointer; }
    @media (max-width: 760px) {
      .stats { grid-template-columns: repeat(2, minmax(0, 1fr)); }
      .hero { padding: 16px; }
      .block { padding: 14px; }
    }
  `]
})
export class SubjectDetailComponent {
  private route = inject(ActivatedRoute);
  private router = inject(Router);
  private pedagogy = inject(PedagogyService);
  private quizService = inject(QuizService);
  private courseService = inject(CourseService);
  private liveService = inject(LiveSessionService);
  private auth = inject(AuthService);
  private confirm = inject(ConfirmDialogService);
  private toast = inject(ToastService);

  private subjectId = '';
  detail = signal<SubjectDetail | null>(null);
  loading = signal(true);
  error = signal('');
  forbidden = signal(false);
  busy = signal(false);
  launching = signal<string | null>(null);
  picker = signal<'quiz' | 'course' | null>(null);

  backLink = computed(() => this.detail()?.canManage ? '/app/programme' : '/app/mes-matieres');
  backLabel = computed(() => this.detail()?.canManage ? 'Programme pédagogique' : 'Mes matières');

  /** Moyenne des élèves ayant joué au moins un quiz de la matière. */
  classAverage = computed(() => {
    const played = (this.detail()?.students ?? []).filter(s => s.quizzesCompletedCount > 0);
    if (played.length === 0) return null;
    return Math.round(played.reduce((sum, s) => sum + s.averageScorePercent, 0) / played.length * 10) / 10;
  });

  /** Vos quiz (et ceux du propriétaire qui gère la classe) pas encore rattachés. */
  availableQuizzes = computed(() => {
    const me = this.auth.currentUser()?.id;
    const attached = new Set((this.detail()?.quizzes ?? []).map(q => q.id));
    return this.quizService.getQuizzes()().filter(q => q.creatorId === me && !attached.has(q.id));
  });

  availableCourses = computed(() => {
    const me = this.auth.currentUser()?.id;
    const attached = new Set((this.detail()?.courses ?? []).map(c => c.id));
    return this.courseService.getCourses()().filter(c => c.creatorId === me && !attached.has(c.id));
  });

  constructor() {
    this.route.paramMap.pipe(takeUntilDestroyed()).subscribe(params => {
      this.subjectId = params.get('id') ?? '';
      this.reload();
    });
  }

  async reload(): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    this.forbidden.set(false);
    try {
      this.detail.set(await this.pedagogy.subject(this.subjectId));
    } catch (err) {
      const status = err instanceof HttpErrorResponse ? err.status : 0;
      this.forbidden.set(status === 403 || status === 404);
      this.error.set(apiErrorMessage(err, 'Impossible de charger la matière.'));
    } finally {
      this.loading.set(false);
    }
  }

  async attachQuiz(quizId: string): Promise<void> {
    if (await this.update(() => this.pedagogy.attachQuiz(this.subjectId, quizId), 'Quiz rattaché : il est proposé aux élèves de la classe.')) {
      this.picker.set(null);
    }
  }

  async attachCourse(courseId: string): Promise<void> {
    if (await this.update(() => this.pedagogy.attachCourse(this.subjectId, courseId), 'Cours rattaché : il apparaît dans l\'espace des élèves.')) {
      this.picker.set(null);
    }
  }

  async detachQuiz(quiz: SubjectQuiz): Promise<void> {
    const ok = await this.confirm.confirm({
      title: 'Retirer le quiz',
      message: `« ${quiz.title} » sera retiré de la matière et ne sera plus proposé aux élèves de la classe (sauf s'il est rattaché à une autre de ses matières). Les résultats déjà obtenus sont conservés.`,
      confirmText: 'Retirer',
      cancelText: 'Annuler',
      variant: 'danger',
      icon: 'trash'
    });
    if (ok) await this.update(() => this.pedagogy.detachQuiz(this.subjectId, quiz.id), 'Quiz retiré de la matière.');
  }

  async detachCourse(course: SubjectCourse): Promise<void> {
    const ok = await this.confirm.confirm({
      title: 'Retirer le cours',
      message: `« ${course.title} » sera retiré de la matière et de l'espace des élèves de la classe (sauf s'il est rattaché à une autre de ses matières).`,
      confirmText: 'Retirer',
      cancelText: 'Annuler',
      variant: 'danger',
      icon: 'trash'
    });
    if (ok) await this.update(() => this.pedagogy.detachCourse(this.subjectId, course.id), 'Cours retiré de la matière.');
  }

  async launchLive(item: SubjectQuiz): Promise<void> {
    const d = this.detail();
    if (!d || this.launching()) return;
    this.launching.set(item.id);
    try {
      const quiz = await this.quizService.fetchQuizForLive(item.id);
      if (!quiz) {
        this.toast.error("Ce quiz n'est plus disponible.");
        return;
      }
      const sessionId = await this.liveService.launchLiveSession(quiz, {
        audienceType: 'CLASS',
        targetClassId: d.classId,
        targetClassName: d.className
      });
      this.router.navigate(['/app/live/host', sessionId]);
    } catch (err) {
      this.toast.apiError(err, 'Impossible de lancer le Live. Réessayez.');
    } finally {
      this.launching.set(null);
    }
  }

  private async update(action: () => Promise<SubjectDetail>, success: string): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    try {
      this.detail.set(await action());
      this.toast.success(success);
      return true;
    } catch (err) {
      const status = err instanceof HttpErrorResponse ? err.status : 0;
      this.toast.apiError(err, "L'opération a échoué. Réessayez.");
      if (status === 403) this.reload();
      return false;
    } finally {
      this.busy.set(false);
    }
  }
}
