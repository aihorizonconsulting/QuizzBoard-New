import { Component, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { PedagogyService } from '../../../core/services/pedagogy.service';
import { apiErrorMessage } from '../../../core/services/toast.service';
import { MySubject } from '../../../core/models/pedagogy.model';
import { IconComponent } from '../../../shared/components/icon/icon.component';

interface ClassGroup {
  classId: string;
  className: string;
  classCode: string;
  promotionLabel: string | null;
  ownerName: string;
  studentsCount: number;
  subjects: MySubject[];
}

/** Espace de l'enseignant affecté : les matières que des propriétaires de classe lui ont confiées. */
@Component({
  selector: 'app-my-subjects',
  standalone: true,
  imports: [CommonModule, RouterLink, IconComponent],
  template: `
    <div class="my-subjects animate-fade-in">
      <div class="page-head">
        <div>
          <h1 class="h1">Mes matières</h1>
          <p class="body-small">
            Les matières que d'autres enseignants vous ont confiées dans leurs classes. Ouvrez une matière pour y rattacher
            vos cours et vos quiz, lancer un Live et suivre les résultats des élèves.
          </p>
        </div>
        <span class="badge badge-primary">{{ subjects().length }} matière{{ subjects().length > 1 ? 's' : '' }}</span>
      </div>

      @if (loading()) {
        <div class="card state"><span class="btn-spinner dark"></span><span>Chargement de vos matières…</span></div>
      } @else if (error()) {
        <div class="card state error">
          <app-icon name="alert" [size]="16" color="var(--color-danger)"></app-icon>
          <span>{{ error() }}</span>
          <button type="button" class="btn btn-outline btn-sm" (click)="load()">Réessayer</button>
        </div>
      } @else if (subjects().length === 0) {
        <div class="empty-state-box">
          <div class="empty-icon-wrap"><app-icon name="book-open" [size]="26" color="var(--color-text-secondary)"></app-icon></div>
          <h2 class="h3">Aucune matière ne vous est affectée</h2>
          <p class="body-small">Lorsqu'un propriétaire de classe vous affecte une matière, elle apparaît ici et vous recevez une notification.</p>
          <a routerLink="/app/programme" class="btn btn-outline btn-sm">Gérer le programme de mes classes</a>
        </div>
      } @else {
        @for (g of groups(); track g.classId) {
          <section class="group">
            <div class="group-head">
              <h2 class="h3">{{ g.className }} <span class="code">{{ g.classCode }}</span></h2>
              <span class="group-meta">{{ g.promotionLabel || 'Sans promotion' }} · Responsable : {{ g.ownerName }} · {{ g.studentsCount }} élève{{ g.studentsCount > 1 ? 's' : '' }}</span>
            </div>
            <div class="cards">
              @for (s of g.subjects; track s.id) {
                <a class="card subject-card" [routerLink]="['/app/matieres', s.id]">
                  <span class="badge badge-navy unit">{{ s.unitCode ? s.unitCode + ' · ' : '' }}{{ s.unitTitle }}</span>
                  <strong class="title">{{ s.title }}</strong>
                  <span class="meta">coef. {{ s.coefficient ?? 1 }} · {{ s.hours ?? 0 }} h</span>
                  <div class="counts">
                    <span><app-icon name="file-text" [size]="13"></app-icon> {{ s.quizzesCount }} quiz</span>
                    <span><app-icon name="book-open" [size]="13"></app-icon> {{ s.coursesCount }} cours</span>
                    <span><app-icon name="users" [size]="13"></app-icon> {{ s.studentsCount }} élèves</span>
                  </div>
                  <span class="open">Ouvrir la matière <app-icon name="arrow-right" [size]="13"></app-icon></span>
                </a>
              }
            </div>
          </section>
        }
      }
    </div>
  `,
  styles: [`
    .my-subjects { display: flex; flex-direction: column; gap: 18px; }
    .empty-state-box .h3 { margin: 0 0 6px; }
    .empty-state-box p { margin: 0 0 16px; }
    .page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
    .page-head .h1 { margin: 0 0 4px; }
    .page-head p { max-width: 720px; margin: 0; }
    .state { display: flex; align-items: center; gap: 10px; padding: 18px; flex-wrap: wrap; font-size: 14px; }
    .state.error { color: var(--color-danger); }
    .btn-spinner.dark { border-color: rgba(3, 36, 71, 0.2); border-top-color: var(--color-navy); }
    .group { display: flex; flex-direction: column; gap: 10px; }
    .group-head { display: flex; flex-direction: column; gap: 2px; }
    .group-head .h3 { margin: 0; font-size: 16px; display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
    .code { font-size: 11.5px; background: var(--color-background); border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: 2px 8px; color: var(--color-text-secondary); }
    .group-meta { font-size: 12.5px; color: var(--color-text-secondary); }
    .cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(260px, 1fr)); gap: 12px; }
    .subject-card { padding: 16px; display: flex; flex-direction: column; gap: 8px; text-decoration: none; color: inherit; transition: box-shadow .15s ease, transform .15s ease; }
    .subject-card:hover { box-shadow: var(--shadow-md); transform: translateY(-1px); }
    .unit { align-self: flex-start; max-width: 100%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
    .title { font-size: 16px; color: var(--color-navy); }
    .meta { font-size: 12.5px; color: var(--color-text-secondary); }
    .counts { display: flex; flex-wrap: wrap; gap: 10px; font-size: 12.5px; color: var(--color-text-secondary); }
    .counts span { display: inline-flex; align-items: center; gap: 4px; }
    .open { margin-top: 4px; display: inline-flex; align-items: center; gap: 4px; font-weight: 700; font-size: 13px; color: var(--color-navy); }
  `]
})
export class MySubjectsComponent {
  private pedagogy = inject(PedagogyService);

  subjects = signal<MySubject[]>([]);
  loading = signal(true);
  error = signal('');

  groups = computed<ClassGroup[]>(() => {
    const byClass = new Map<string, ClassGroup>();
    for (const s of this.subjects()) {
      const group = byClass.get(s.classId) ?? {
        classId: s.classId, className: s.className, classCode: s.classCode, promotionLabel: s.promotionLabel,
        ownerName: s.ownerName, studentsCount: s.studentsCount, subjects: []
      };
      group.subjects.push(s);
      byClass.set(s.classId, group);
    }
    return [...byClass.values()];
  });

  constructor() {
    this.load();
  }

  async load(): Promise<void> {
    this.loading.set(true);
    this.error.set('');
    try {
      this.subjects.set(await this.pedagogy.mySubjects());
    } catch (err) {
      this.error.set(apiErrorMessage(err, 'Impossible de charger vos matières.'));
    } finally {
      this.loading.set(false);
    }
  }
}
