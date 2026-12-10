import { Component, OnDestroy, effect, inject, input, output, signal, untracked } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { PedagogyService } from '../../../core/services/pedagogy.service';
import { ConfirmDialogService } from '../../../core/services/confirm-dialog.service';
import { ToastService, apiErrorMessage } from '../../../core/services/toast.service';
import {
  ClassProgram,
  ProgramSubject,
  SubjectTeacher,
  TeacherCandidate,
  TeachingUnit
} from '../../../core/models/pedagogy.model';
import { IconComponent } from '../icon/icon.component';

const EMAIL = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

interface UnitDraft { id: string | null; code: string; title: string; credits: number | null; coefficient: number | null; }
interface SubjectDraft { id: string | null; unitId: string; title: string; coefficient: number | null; hours: number | null; }

/**
 * Programme d'une classe : UE et matières, totaux (matières, crédits, heures) et affectation des matières
 * aux enseignants. Le propriétaire gère tout ; un enseignant affecté voit le programme et ouvre ses matières.
 */
@Component({
  selector: 'app-class-program',
  standalone: true,
  imports: [CommonModule, FormsModule, IconComponent],
  template: `
    <section class="program card">
      <header class="program-head">
        <div class="program-intro">
          <h3 class="h3 program-title">
            <app-icon name="layers" [size]="18" color="var(--color-navy)"></app-icon>
            <span>Programme : UE et matières</span>
          </h3>
          <p class="body-small">
            @if (program()?.canManage) {
              Organisez la classe en unités d'enseignement (UE) et en matières, puis affectez chaque matière à un ou plusieurs enseignants.
            } @else {
              Programme de la classe {{ program()?.className }} ({{ program()?.ownerName }}). Vos matières sont signalées.
            }
          </p>
        </div>
        @if (canEdit()) {
          <button type="button" class="btn btn-primary btn-sm" (click)="openUnitForm()">
            <app-icon name="plus" [size]="15" color="var(--color-navy)"></app-icon>
            <span>Nouvelle UE</span>
          </button>
        }
      </header>

      @if (program(); as p) {
        <div class="totals">
          <span class="total"><strong>{{ p.totals.units }}</strong> UE</span>
          <span class="total"><strong>{{ p.totals.subjects }}</strong> matière{{ p.totals.subjects > 1 ? 's' : '' }}</span>
          <span class="total"><strong>{{ p.totals.credits }}</strong> crédit{{ p.totals.credits > 1 ? 's' : '' }}</span>
          <span class="total"><strong>{{ p.totals.hours }}</strong> h</span>
        </div>
        @if (readOnly()) {
          <p class="readonly-note">
            <app-icon name="lock" [size]="13" color="#B45309"></app-icon>
            <span>Promotion archivée : le programme est en lecture seule.</span>
          </p>
        }
      }

      @if (loading()) {
        <div class="state-line"><span class="btn-spinner dark"></span><span>Chargement du programme…</span></div>
      } @else if (loadError()) {
        <div class="state-line error">
          <app-icon name="alert" [size]="15" color="var(--color-danger)"></app-icon>
          <span>{{ loadError() }}</span>
          <button type="button" class="btn btn-outline btn-sm" (click)="load()">Réessayer</button>
        </div>
      } @else if (program(); as p) {
        @if (p.units.length === 0) {
          <div class="empty">
            <app-icon name="layers" [size]="26" color="var(--color-text-secondary)"></app-icon>
            <p>Aucune UE pour l'instant.</p>
            @if (canEdit()) {
              <button type="button" class="btn btn-outline btn-sm" (click)="openUnitForm()">Créer la première UE</button>
            }
          </div>
        }

        @for (unit of p.units; track unit.id; let first = $first; let last = $last) {
          <article class="unit">
            <div class="unit-head">
              <div class="unit-heading">
                <div class="unit-name">
                  @if (unit.code) { <span class="unit-code">{{ unit.code }}</span> }
                  <span>{{ unit.title }}</span>
                </div>
                <div class="unit-meta">
                  {{ unit.credits ?? 0 }} crédit{{ (unit.credits ?? 0) > 1 ? 's' : '' }} · coef. {{ unit.coefficient ?? 1 }}
                  · {{ unit.subjects.length }} matière{{ unit.subjects.length > 1 ? 's' : '' }} · {{ unit.hours }} h
                </div>
              </div>
              @if (canEdit()) {
                <div class="row-actions">
                  <button type="button" class="icon-btn" title="Monter" [disabled]="first || busy()" (click)="moveUnit(unit, -1)">↑</button>
                  <button type="button" class="icon-btn" title="Descendre" [disabled]="last || busy()" (click)="moveUnit(unit, 1)">↓</button>
                  <button type="button" class="icon-btn" title="Modifier l'UE" (click)="openUnitForm(unit)"><app-icon name="edit" [size]="14"></app-icon></button>
                  <button type="button" class="icon-btn danger" title="Supprimer l'UE" (click)="deleteUnit(unit)"><app-icon name="trash" [size]="14"></app-icon></button>
                  <button type="button" class="btn btn-outline btn-sm" (click)="openSubjectForm(unit)">
                    <app-icon name="plus" [size]="13"></app-icon><span>Matière</span>
                  </button>
                </div>
              }
            </div>

            <ul class="subjects">
              @for (s of unit.subjects; track s.id; let sFirst = $first; let sLast = $last) {
                <li class="subject" [class.mine]="s.mine">
                  <div class="subject-main">
                    <div class="subject-title">
                      <span>{{ s.title }}</span>
                      @if (s.mine) { <span class="badge badge-primary mini">Ma matière</span> }
                      @if (s.defaultSubject) {
                        <span class="badge mini badge-default" title="Reçoit les quiz assignés à la classe sans autre matière choisie. Vous pouvez la renommer.">Par défaut</span>
                      }
                    </div>
                    <div class="subject-meta">
                      coef. {{ s.coefficient ?? 1 }} · {{ s.hours ?? 0 }} h · {{ s.quizzesCount }} quiz · {{ s.coursesCount }} cours
                    </div>
                    <div class="teachers">
                      @for (t of s.teachers; track t.email) {
                        <span class="teacher-chip" [class.pending]="!t.registered" [title]="t.email">
                          <app-icon name="user" [size]="12"></app-icon>
                          <span>{{ t.name }}</span>
                          @if (!t.registered) { <em>invitation envoyée</em> }
                        </span>
                      } @empty {
                        <span class="no-teacher">Aucun enseignant affecté</span>
                      }
                    </div>
                  </div>
                  <div class="row-actions">
                    @if (canEdit()) {
                      <button type="button" class="icon-btn" title="Monter" [disabled]="sFirst || busy()" (click)="moveSubject(unit, s, -1)">↑</button>
                      <button type="button" class="icon-btn" title="Descendre" [disabled]="sLast || busy()" (click)="moveSubject(unit, s, 1)">↓</button>
                      <button type="button" class="icon-btn" title="Modifier la matière" (click)="openSubjectForm(unit, s)"><app-icon name="edit" [size]="14"></app-icon></button>
                      <button type="button" class="icon-btn danger" title="Supprimer la matière" (click)="deleteSubject(s)"><app-icon name="trash" [size]="14"></app-icon></button>
                    }
                    @if (program()?.canManage) {
                      <button type="button" class="btn btn-outline btn-sm" (click)="openTeachers(s)">
                        <app-icon name="users" [size]="13"></app-icon><span>Enseignants ({{ s.teachers.length }})</span>
                      </button>
                    }
                    @if (program()?.canManage || s.mine) {
                      <button type="button" class="btn btn-primary btn-sm" (click)="openSubject(s)">Ouvrir</button>
                    }
                  </div>
                </li>
              } @empty {
                <li class="subject-empty">
                  Aucune matière dans cette UE.
                  @if (canEdit()) { <button type="button" class="link-btn" (click)="openSubjectForm(unit)">Ajouter une matière</button> }
                </li>
              }
            </ul>
          </article>
        }
      }
    </section>

    <!-- FORMULAIRE UE -->
    @if (unitDraft(); as d) {
      <div class="modal-backdrop" (click)="unitDraft.set(null)">
        <form class="dialog card" (click)="$event.stopPropagation()" (ngSubmit)="saveUnit()">
          <h3 class="h3">{{ d.id ? "Modifier l'UE" : 'Nouvelle UE' }}</h3>
          <div class="grid-2">
            <label class="field">
              <span class="field-label">Code</span>
              <input class="input-field" name="code" [(ngModel)]="d.code" maxlength="30" placeholder="ex : UE1">
            </label>
            <label class="field">
              <span class="field-label">Crédits</span>
              <input class="input-field" name="credits" type="number" min="0" max="60" [(ngModel)]="d.credits" placeholder="ex : 6">
            </label>
          </div>
          <label class="field">
            <span class="field-label">Intitulé *</span>
            <input class="input-field" name="title" [(ngModel)]="d.title" maxlength="150" placeholder="ex : Informatique fondamentale" required>
          </label>
          <label class="field">
            <span class="field-label">Coefficient</span>
            <input class="input-field" name="coefficient" type="number" min="0" max="100" step="0.5" [(ngModel)]="d.coefficient" placeholder="ex : 2">
          </label>
          @if (formError()) { <p class="form-error">{{ formError() }}</p> }
          <div class="dialog-actions">
            <button type="button" class="btn btn-outline" (click)="unitDraft.set(null)">Annuler</button>
            <button type="submit" class="btn btn-primary" [disabled]="busy()">{{ busy() ? 'Enregistrement…' : 'Enregistrer' }}</button>
          </div>
        </form>
      </div>
    }

    <!-- FORMULAIRE MATIÈRE -->
    @if (subjectDraft(); as d) {
      <div class="modal-backdrop" (click)="subjectDraft.set(null)">
        <form class="dialog card" (click)="$event.stopPropagation()" (ngSubmit)="saveSubject()">
          <h3 class="h3">{{ d.id ? 'Modifier la matière' : 'Nouvelle matière' }}</h3>
          <label class="field">
            <span class="field-label">Intitulé *</span>
            <input class="input-field" name="title" [(ngModel)]="d.title" maxlength="150" placeholder="ex : Algorithmique" required>
          </label>
          <div class="grid-2">
            <label class="field">
              <span class="field-label">Coefficient</span>
              <input class="input-field" name="coefficient" type="number" min="0" max="100" step="0.5" [(ngModel)]="d.coefficient" placeholder="ex : 3">
            </label>
            <label class="field">
              <span class="field-label">Volume horaire (h)</span>
              <input class="input-field" name="hours" type="number" min="0" max="2000" [(ngModel)]="d.hours" placeholder="ex : 40">
            </label>
          </div>
          <label class="field">
            <span class="field-label">UE</span>
            <select class="select-field input-field" name="unitId" [(ngModel)]="d.unitId">
              @for (u of program()?.units ?? []; track u.id) {
                <option [value]="u.id">{{ u.code ? u.code + ' — ' : '' }}{{ u.title }}</option>
              }
            </select>
          </label>
          @if (formError()) { <p class="form-error">{{ formError() }}</p> }
          <div class="dialog-actions">
            <button type="button" class="btn btn-outline" (click)="subjectDraft.set(null)">Annuler</button>
            <button type="submit" class="btn btn-primary" [disabled]="busy()">{{ busy() ? 'Enregistrement…' : 'Enregistrer' }}</button>
          </div>
        </form>
      </div>
    }

    <!-- ENSEIGNANTS D'UNE MATIÈRE -->
    @if (teachersSubject(); as s) {
      <div class="modal-backdrop" (click)="closeTeachers()">
        <div class="dialog card teachers-dialog" (click)="$event.stopPropagation()">
          <div class="dialog-head">
            <h3 class="h3">Enseignants — {{ s.title }}</h3>
            <button type="button" class="icon-btn" title="Fermer" (click)="closeTeachers()"><app-icon name="x" [size]="16"></app-icon></button>
          </div>
          <p class="body-small">
            Un enseignant affecté accède à la classe et gère cette matière : cours, quiz, Live et résultats des élèves.
            Vous gardez le contrôle total, et un enseignant désaffecté perd l'accès immédiatement.
          </p>

          <div class="assigned">
            @for (t of s.teachers; track t.email) {
              <div class="assigned-row">
                <div class="who">
                  <strong>{{ t.name }}</strong>
                  <span>{{ t.email }}</span>
                  @if (!t.registered) { <span class="badge badge-warning mini">Invitation envoyée : pas encore inscrit</span> }
                </div>
                <button type="button" class="btn btn-outline btn-sm danger-text" [disabled]="busy()" (click)="unassign(s, t)">Désaffecter</button>
              </div>
            } @empty {
              <p class="no-teacher">Aucun enseignant n'est affecté à cette matière.</p>
            }
          </div>

          @if (canEdit()) {
            <label class="field">
              <span class="field-label">Affecter un enseignant</span>
              <input class="input-field" name="teacherQuery" [ngModel]="query()" (ngModelChange)="onQuery($event)"
                     placeholder="Nom ou email de l'enseignant (3 caractères minimum)" autocomplete="off">
            </label>
            <div class="candidates">
              @if (searching()) {
                <div class="state-line"><span class="btn-spinner dark"></span><span>Recherche…</span></div>
              }
              @for (c of candidates(); track c.userId) {
                <div class="assigned-row">
                  <div class="who"><strong>{{ c.name }}</strong><span>{{ c.maskedEmail }}</span></div>
                  <button type="button" class="btn btn-primary btn-sm" [disabled]="busy()" (click)="assign(s, { userId: c.userId })">Affecter</button>
                </div>
              }
              @if (canInvite()) {
                <div class="assigned-row invite">
                  <div class="who">
                    <strong>{{ query().trim() }}</strong>
                    <span>Aucun compte formateur trouvé avec cet email : il recevra une invitation à s'inscrire.</span>
                  </div>
                  <button type="button" class="btn btn-primary btn-sm" [disabled]="busy()" (click)="assign(s, { email: query().trim() })">Inviter et affecter</button>
                </div>
              }
              @if (!searching() && query().trim().length >= 3 && candidates().length === 0 && !canInvite()) {
                <p class="no-teacher">Aucun formateur trouvé. Saisissez son adresse email complète pour l'inviter.</p>
              }
            </div>
          }
          @if (formError()) { <p class="form-error">{{ formError() }}</p> }
        </div>
      </div>
    }
  `,
  styles: [`
    :host { display: block; }
    .program { padding: 20px; display: flex; flex-direction: column; gap: 14px; }
    .program-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
    .program-intro { flex: 1; min-width: 220px; }
    .program-title { display: flex; align-items: center; gap: 8px; margin: 0 0 4px; font-size: 16px; }
    .totals { display: flex; flex-wrap: wrap; gap: 8px; }
    .total { background: var(--color-background); border: 1px solid var(--color-border); border-radius: var(--radius-full);
      padding: 4px 12px; font-size: 12.5px; color: var(--color-text-secondary); }
    .total strong { color: var(--color-navy); font-size: 14px; }
    .readonly-note { display: flex; align-items: center; gap: 6px; font-size: 12.5px; color: #B45309; margin: 0; }
    .state-line { display: flex; align-items: center; gap: 10px; font-size: 13px; color: var(--color-text-secondary); flex-wrap: wrap; }
    .state-line.error { color: var(--color-danger); }
    .btn-spinner.dark { border-color: rgba(3, 36, 71, 0.2); border-top-color: var(--color-navy); }
    .empty { display: flex; flex-direction: column; align-items: center; gap: 8px; padding: 24px; border: 1.5px dashed var(--color-border);
      border-radius: var(--radius-lg); color: var(--color-text-secondary); font-size: 13px; }
    .empty p { margin: 0; }
    .unit { border: 1px solid var(--color-border); border-radius: var(--radius-lg); overflow: hidden; }
    .unit-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; flex-wrap: wrap;
      padding: 12px 14px; background: var(--color-background); border-bottom: 1px solid var(--color-border); }
    .unit-heading { min-width: 0; flex: 1; }
    .unit-name { display: flex; align-items: center; gap: 8px; font-weight: 800; color: var(--color-navy); font-size: 14.5px; flex-wrap: wrap; }
    .unit-code { background: var(--color-navy); color: #fff; border-radius: var(--radius-sm); padding: 2px 8px; font-size: 11.5px; letter-spacing: .04em; }
    .unit-meta { font-size: 12px; color: var(--color-text-secondary); margin-top: 3px; }
    .row-actions { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
    .icon-btn { width: 30px; height: 30px; border-radius: var(--radius-sm); border: 1px solid var(--color-border); background: #fff;
      display: inline-flex; align-items: center; justify-content: center; cursor: pointer; color: var(--color-navy); font-weight: 700; }
    .icon-btn:hover:not(:disabled) { background: var(--color-background); }
    .icon-btn:disabled { opacity: .4; cursor: not-allowed; }
    .icon-btn.danger { color: var(--color-danger); }
    .subjects { list-style: none; margin: 0; padding: 0; }
    .subject { display: flex; justify-content: space-between; align-items: center; gap: 12px; padding: 12px 14px; flex-wrap: wrap; }
    .subject + .subject { border-top: 1px solid var(--color-border); }
    .subject.mine { background: #FFFBEB; }
    .subject-main { min-width: 0; flex: 1 1 260px; display: flex; flex-direction: column; gap: 4px; }
    .subject-title { display: flex; align-items: center; gap: 8px; font-weight: 700; color: var(--color-navy); font-size: 14px; flex-wrap: wrap; }
    .subject-meta { font-size: 12px; color: var(--color-text-secondary); }
    .badge-default { background: #F1F5F9; color: #475569; border: 1px solid #E2E8F0; }
    .teachers { display: flex; flex-wrap: wrap; gap: 6px; }
    .teacher-chip { display: inline-flex; align-items: center; gap: 5px; font-size: 12px; padding: 3px 9px; border-radius: var(--radius-full);
      background: var(--color-navy-light); color: var(--color-navy); }
    .teacher-chip.pending { background: var(--color-warning-light); color: #92400E; }
    .teacher-chip em { font-style: normal; font-size: 11px; opacity: .85; }
    .no-teacher { font-size: 12px; color: var(--color-text-secondary); margin: 0; }
    .subject-empty { padding: 12px 14px; font-size: 13px; color: var(--color-text-secondary); }
    .link-btn { background: none; border: none; color: var(--color-navy); font-weight: 700; text-decoration: underline; cursor: pointer; padding: 0 4px; }
    .badge.mini { font-size: 10.5px; padding: 2px 8px; }
    .dialog { width: 100%; max-width: 480px; padding: 22px; display: flex; flex-direction: column; gap: 12px; max-height: 90vh; overflow-y: auto; }
    .dialog .h3 { margin: 0; }
    .dialog-head { display: flex; justify-content: space-between; align-items: center; gap: 10px; }
    .teachers-dialog { max-width: 560px; }
    .field { display: flex; flex-direction: column; gap: 5px; }
    .field-label { font-size: 12px; font-weight: 700; color: var(--color-navy); }
    .grid-2 { display: grid; grid-template-columns: 1fr 1fr; gap: 10px; }
    .form-error { color: var(--color-danger); font-size: 13px; margin: 0; }
    .dialog-actions { display: flex; justify-content: flex-end; gap: 8px; flex-wrap: wrap; }
    .assigned, .candidates { display: flex; flex-direction: column; gap: 8px; }
    .assigned-row { display: flex; justify-content: space-between; align-items: center; gap: 10px; padding: 10px 12px;
      border: 1px solid var(--color-border); border-radius: var(--radius-md); flex-wrap: wrap; }
    .assigned-row.invite { border-style: dashed; }
    .who { display: flex; flex-direction: column; gap: 2px; min-width: 0; font-size: 13px; }
    .who strong { color: var(--color-navy); }
    .who span { color: var(--color-text-secondary); font-size: 12px; word-break: break-all; }
    .danger-text { color: var(--color-danger); border-color: var(--color-danger-light); }
    @media (max-width: 600px) {
      .program { padding: 14px; }
      .grid-2 { grid-template-columns: 1fr; }
      .unit-head { flex-direction: column; align-items: stretch; }
      .unit-heading { flex: none; }
      .subject .row-actions { width: 100%; }
    }
  `]
})
export class ClassProgramComponent implements OnDestroy {
  classId = input.required<string>();
  /** Promotion archivée : programme consultable seulement. */
  readOnly = input(false);
  /** Incrémenté par la page parente quand elle change les quiz de la classe : le programme est rechargé. */
  refreshKey = input(0);
  /**
   * Programme affiché, à chaque chargement et après chaque modification (une suppression peut retirer des quiz
   * de la classe) : la page parente s'en sert pour les matières des quiz et pour se mettre à jour.
   */
  programChange = output<ClassProgram>();

  private pedagogy = inject(PedagogyService);
  private confirm = inject(ConfirmDialogService);
  private toast = inject(ToastService);
  private router = inject(Router);

  program = signal<ClassProgram | null>(null);
  loading = signal(true);
  loadError = signal('');
  busy = signal(false);
  formError = signal('');
  unitDraft = signal<UnitDraft | null>(null);
  subjectDraft = signal<SubjectDraft | null>(null);
  teachersSubject = signal<ProgramSubject | null>(null);
  query = signal('');
  candidates = signal<TeacherCandidate[]>([]);
  searching = signal(false);
  private searchTimer: ReturnType<typeof setTimeout> | null = null;
  private searchSeq = 0;

  constructor() {
    effect(() => {
      const id = this.classId();
      this.refreshKey();
      untracked(() => this.load(id));
    });
  }

  ngOnDestroy(): void {
    if (this.searchTimer) clearTimeout(this.searchTimer);
  }

  canEdit(): boolean {
    return !!this.program()?.canManage && !this.readOnly();
  }

  async load(id = this.classId()): Promise<void> {
    this.loading.set(true);
    this.loadError.set('');
    try {
      const program = await this.pedagogy.program(id);
      this.program.set(program);
      this.programChange.emit(program);
    } catch (err) {
      this.loadError.set(apiErrorMessage(err, 'Impossible de charger le programme de la classe.'));
    } finally {
      this.loading.set(false);
    }
  }

  // ---------------------------------------------------------------- UE

  openUnitForm(unit?: TeachingUnit): void {
    this.formError.set('');
    this.unitDraft.set(unit
      ? { id: unit.id, code: unit.code ?? '', title: unit.title, credits: unit.credits, coefficient: unit.coefficient }
      : { id: null, code: '', title: '', credits: null, coefficient: null });
  }

  async saveUnit(): Promise<void> {
    const d = this.unitDraft();
    if (!d) return;
    if (!d.title.trim()) {
      this.formError.set("L'intitulé de l'UE est obligatoire.");
      return;
    }
    const form = { code: d.code.trim(), title: d.title.trim(), credits: numberOrNull(d.credits), coefficient: numberOrNull(d.coefficient) };
    const ok = await this.run(() => d.id ? this.pedagogy.updateUnit(d.id, form) : this.pedagogy.createUnit(this.classId(), form),
      d.id ? 'UE modifiée.' : 'UE créée.');
    if (ok) this.unitDraft.set(null);
  }

  async deleteUnit(unit: TeachingUnit): Promise<void> {
    const confirmed = await this.confirm.confirm({
      title: "Supprimer l'UE",
      message: unit.subjects.length
        ? `L'UE « ${unit.title} » et ses ${unit.subjects.length} matière(s) seront supprimées ; les enseignants affectés perdront l'accès.`
          + quizWarning(unit.subjects.reduce((n, s) => n + s.quizzesCount, 0))
        : `Supprimer l'UE « ${unit.title} » ?`,
      confirmText: 'Supprimer',
      cancelText: 'Annuler',
      variant: 'danger',
      icon: 'trash'
    });
    if (confirmed) await this.run(() => this.pedagogy.deleteUnit(unit.id), 'UE supprimée.');
  }

  async moveUnit(unit: TeachingUnit, delta: number): Promise<void> {
    const ids = (this.program()?.units ?? []).map(u => u.id);
    const ordered = move(ids, ids.indexOf(unit.id), delta);
    if (ordered) await this.run(() => this.pedagogy.reorderUnits(this.classId(), ordered));
  }

  // ---------------------------------------------------------------- Matières

  openSubjectForm(unit: TeachingUnit, subject?: ProgramSubject): void {
    this.formError.set('');
    this.subjectDraft.set(subject
      ? { id: subject.id, unitId: unit.id, title: subject.title, coefficient: subject.coefficient, hours: subject.hours }
      : { id: null, unitId: unit.id, title: '', coefficient: null, hours: null });
  }

  async saveSubject(): Promise<void> {
    const d = this.subjectDraft();
    if (!d) return;
    if (!d.title.trim()) {
      this.formError.set("L'intitulé de la matière est obligatoire.");
      return;
    }
    const form = { title: d.title.trim(), coefficient: numberOrNull(d.coefficient), hours: numberOrNull(d.hours) };
    const ok = await this.run(
      () => d.id ? this.pedagogy.updateSubject(d.id, { ...form, unitId: d.unitId }) : this.pedagogy.createSubject(d.unitId, form),
      d.id ? 'Matière modifiée.' : 'Matière créée.');
    if (ok) this.subjectDraft.set(null);
  }

  async deleteSubject(subject: ProgramSubject): Promise<void> {
    const confirmed = await this.confirm.confirm({
      title: 'Supprimer la matière',
      message: (subject.teachers.length
        ? `La matière « ${subject.title} » sera supprimée et ses ${subject.teachers.length} enseignant(s) perdront l'accès.`
        : `Supprimer la matière « ${subject.title} » ?`) + quizWarning(subject.quizzesCount),
      confirmText: 'Supprimer',
      cancelText: 'Annuler',
      variant: 'danger',
      icon: 'trash'
    });
    if (confirmed) await this.run(() => this.pedagogy.deleteSubject(subject.id), 'Matière supprimée.');
  }

  async moveSubject(unit: TeachingUnit, subject: ProgramSubject, delta: number): Promise<void> {
    const ids = unit.subjects.map(s => s.id);
    const ordered = move(ids, ids.indexOf(subject.id), delta);
    if (ordered) await this.run(() => this.pedagogy.reorderSubjects(unit.id, ordered));
  }

  openSubject(subject: ProgramSubject): void {
    this.router.navigate(['/app/matieres', subject.id]);
  }

  // ---------------------------------------------------------------- Enseignants

  openTeachers(subject: ProgramSubject): void {
    this.formError.set('');
    this.query.set('');
    this.candidates.set([]);
    this.teachersSubject.set(subject);
  }

  closeTeachers(): void {
    this.teachersSubject.set(null);
    this.formError.set('');
  }

  onQuery(value: string): void {
    this.query.set(value);
    this.formError.set('');
    if (this.searchTimer) clearTimeout(this.searchTimer);
    const q = value.trim();
    if (q.length < 3) {
      this.candidates.set([]);
      this.searching.set(false);
      return;
    }
    this.searching.set(true);
    const seq = ++this.searchSeq;
    this.searchTimer = setTimeout(async () => {
      try {
        const found = await this.pedagogy.searchTeachers(q);
        if (seq === this.searchSeq) this.candidates.set(found);
      } catch {
        if (seq === this.searchSeq) this.candidates.set([]);
      } finally {
        if (seq === this.searchSeq) this.searching.set(false);
      }
    }, 300);
  }

  /** Email complet saisi, sans compte formateur correspondant parmi les résultats. */
  canInvite(): boolean {
    const q = this.query().trim().toLowerCase();
    const subject = this.teachersSubject();
    return EMAIL.test(q) && !this.searching() && this.candidates().length === 0
      && !!subject && !subject.teachers.some(t => t.email === q);
  }

  async assign(subject: ProgramSubject, target: { userId?: string; email?: string }): Promise<void> {
    const ok = await this.run(() => this.pedagogy.assignTeacher(subject.id, target),
      target.email ? 'Invitation envoyée et matière affectée.' : 'Enseignant affecté : il a été prévenu.', true);
    if (ok) {
      this.query.set('');
      this.candidates.set([]);
      this.refreshTeachersSubject(subject.id);
    }
  }

  async unassign(subject: ProgramSubject, teacher: SubjectTeacher): Promise<void> {
    const confirmed = await this.confirm.confirm({
      title: "Désaffecter l'enseignant",
      message: `${teacher.name} perdra immédiatement l'accès à la matière « ${subject.title} » et à la classe (s'il n'y enseigne pas d'autre matière).`,
      confirmText: 'Désaffecter',
      cancelText: 'Annuler',
      variant: 'danger',
      icon: 'user'
    });
    if (!confirmed) return;
    const ok = await this.run(() => this.pedagogy.unassignTeacher(subject.id, teacher.email), 'Enseignant désaffecté.', true);
    if (ok) this.refreshTeachersSubject(subject.id);
  }

  private refreshTeachersSubject(subjectId: string): void {
    const updated = this.program()?.units.flatMap(u => u.subjects).find(s => s.id === subjectId) ?? null;
    this.teachersSubject.set(updated);
  }

  // ---------------------------------------------------------------- Exécution

  /** Exécute une modification ; le serveur renvoie le programme à jour. Erreur affichée dans le formulaire ouvert. */
  private async run(action: () => Promise<ClassProgram>, success?: string, inDialog = false): Promise<boolean> {
    if (this.busy()) return false;
    this.busy.set(true);
    this.formError.set('');
    try {
      const program = await action();
      this.program.set(program);
      this.programChange.emit(program);
      if (success) this.toast.success(success);
      return true;
    } catch (err) {
      const message = apiErrorMessage(err, "L'enregistrement a échoué. Réessayez.");
      if (inDialog || this.unitDraft() || this.subjectDraft()) {
        this.formError.set(message);
      } else {
        this.toast.error(message);
      }
      return false;
    } finally {
      this.busy.set(false);
    }
  }
}

/** Un quiz de la classe est toujours dans une matière : supprimer sa seule matière le retire de la classe. */
function quizWarning(quizzes: number): string {
  return quizzes
    ? ` Les ${quizzes} quiz rattaché(s) ne seront plus proposés à la classe, sauf ceux présents dans une autre matière. Les cours restent dans la classe.`
    : ' Les cours restent dans la classe.';
}

function numberOrNull(value: number | string | null | undefined): number | null {
  if (value === null || value === undefined || value === '') return null;
  const n = Number(value);
  return Number.isFinite(n) ? n : null;
}

/** Nouvel ordre après avoir déplacé l'élément d'un rang ; null si impossible. */
function move(ids: string[], index: number, delta: number): string[] | null {
  const target = index + delta;
  if (index < 0 || target < 0 || target >= ids.length) return null;
  const next = [...ids];
  [next[index], next[target]] = [next[target], next[index]];
  return next;
}
