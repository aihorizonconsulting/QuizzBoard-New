import { Component, computed, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterLink } from '@angular/router';
import { ClasseService } from '../../../core/services/classe.service';
import { PromotionService } from '../../../core/services/promotion.service';
import { Classe } from '../../../core/models/classe.model';
import { Promotion } from '../../../core/models/promotion.model';
import { IconComponent } from '../../../shared/components/icon/icon.component';
import { ClassProgramComponent } from '../../../shared/components/class-program/class-program.component';

interface PromotionBranch {
  id: string;
  label: string;
  status: Promotion['status'] | null;
  classes: Classe[];
}

/**
 * Arborescence Promotion → Classes → UE → Matières des classes du formateur. Chaque classe se déplie pour
 * gérer ses UE, ses matières et leurs enseignants.
 */
@Component({
  selector: 'app-programme',
  standalone: true,
  imports: [CommonModule, RouterLink, IconComponent, ClassProgramComponent],
  template: `
    <div class="programme animate-fade-in">
      <div class="page-head">
        <div>
          <h1 class="h1">Programme pédagogique</h1>
          <p class="body-small">Promotion → Classes → UE → Matières. Dépliez une classe pour organiser ses UE et ses matières et affecter les matières à d'autres enseignants.</p>
        </div>
        <a routerLink="/app/mes-matieres" class="btn btn-outline btn-sm">
          <app-icon name="book-open" [size]="14"></app-icon><span>Mes matières</span>
        </a>
      </div>

      @if (promotionService.promotions().length > 0) {
        <div class="filters" role="tablist">
          <button type="button" class="chip" [class.active]="filter() === 'ALL'" (click)="filter.set('ALL')">Toutes</button>
          @for (p of promotionService.promotions(); track p.id) {
            <button type="button" class="chip" [class.active]="filter() === p.id" (click)="filter.set(p.id)">{{ p.name || p.label }}</button>
          }
          <button type="button" class="chip" [class.active]="filter() === 'NONE'" (click)="filter.set('NONE')">Sans promotion</button>
        </div>
      }

      @if (classService.isLoading()) {
        <div class="card state"><span class="btn-spinner dark"></span><span>Chargement de vos classes…</span></div>
      } @else if (branches().length === 0) {
        <div class="empty-state-box">
          <div class="empty-icon-wrap"><app-icon name="school" [size]="26" color="var(--color-text-secondary)"></app-icon></div>
          <h2 class="h3">Aucune classe à organiser</h2>
          <p class="body-small">Créez d'abord une classe ; vous pourrez ensuite y ajouter des UE et des matières.</p>
          <a routerLink="/app/classes" class="btn btn-primary btn-sm">Créer une classe</a>
        </div>
      } @else {
        @for (b of branches(); track b.id) {
          <section class="branch">
            <div class="branch-head">
              <app-icon name="calendar" [size]="16" color="var(--color-navy)"></app-icon>
              <h2 class="h3">{{ b.label }}</h2>
              @if (b.status === 'ARCHIVED') { <span class="badge badge-warning">Archivée</span> }
              @if (b.status === 'UPCOMING') { <span class="badge badge-info">À venir</span> }
              <span class="count">{{ b.classes.length }} classe{{ b.classes.length > 1 ? 's' : '' }}</span>
            </div>
            @for (c of b.classes; track c.id) {
              <div class="class-node card" [class.open]="expanded().has(c.id)">
                <button type="button" class="class-toggle" (click)="toggle(c.id)" [attr.aria-expanded]="expanded().has(c.id)">
                  <span class="dot" [style.background]="c.color || '#0F172A'"></span>
                  <span class="class-name">{{ c.name }}</span>
                  <span class="class-code">{{ c.code }}</span>
                  <span class="class-meta">{{ c.level }} · {{ c.studentsCount }} élève{{ c.studentsCount > 1 ? 's' : '' }}</span>
                  <app-icon name="chevron-down" [size]="16" class="chevron"></app-icon>
                </button>
                @if (expanded().has(c.id)) {
                  <div class="class-body">
                    <app-class-program [classId]="c.id" [readOnly]="b.status === 'ARCHIVED'"></app-class-program>
                  </div>
                }
              </div>
            }
          </section>
        }
      }
    </div>
  `,
  styles: [`
    .programme { display: flex; flex-direction: column; gap: 16px; }
    .empty-state-box .h3 { margin: 0 0 6px; }
    .empty-state-box p { margin: 0 0 16px; }
    .page-head { display: flex; justify-content: space-between; align-items: flex-start; gap: 12px; flex-wrap: wrap; }
    .page-head .h1 { margin: 0 0 4px; }
    .page-head p { max-width: 760px; margin: 0; }
    .filters { display: flex; gap: 8px; flex-wrap: wrap; }
    .chip { border: 1px solid var(--color-border); background: #fff; border-radius: var(--radius-full); padding: 6px 14px; font-size: 13px; font-weight: 600; color: var(--color-navy); cursor: pointer; }
    .chip.active { background: var(--color-navy); color: #fff; border-color: var(--color-navy); }
    .state { display: flex; align-items: center; gap: 10px; padding: 18px; font-size: 14px; }
    .btn-spinner.dark { border-color: rgba(3, 36, 71, 0.2); border-top-color: var(--color-navy); }
    .branch { display: flex; flex-direction: column; gap: 10px; }
    .branch-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
    .branch-head .h3 { margin: 0; font-size: 16px; }
    .count { font-size: 12.5px; color: var(--color-text-secondary); }
    .class-node { padding: 0; overflow: hidden; margin-left: 14px; border-left: 3px solid var(--color-border); }
    .class-node.open { border-left-color: var(--color-primary); }
    .class-toggle { width: 100%; display: flex; align-items: center; gap: 10px; padding: 14px 16px; background: none; border: none; cursor: pointer; text-align: left; flex-wrap: wrap; }
    .dot { width: 10px; height: 10px; border-radius: 50%; flex-shrink: 0; }
    .class-name { font-weight: 800; color: var(--color-navy); font-size: 14.5px; }
    .class-code { font-size: 11.5px; background: var(--color-background); border: 1px solid var(--color-border); border-radius: var(--radius-sm); padding: 2px 8px; color: var(--color-text-secondary); }
    .class-meta { font-size: 12.5px; color: var(--color-text-secondary); flex: 1; }
    .chevron { transition: transform .15s ease; }
    .class-node.open .chevron { transform: rotate(180deg); }
    .class-body { padding: 0 12px 12px; }
    .class-body app-class-program ::ng-deep .program { box-shadow: none; }
    @media (max-width: 600px) {
      .class-node { margin-left: 0; }
      .class-toggle { position: relative; padding-right: 42px; }
      .class-meta { flex-basis: 100%; }
      .chevron { position: absolute; right: 16px; top: 16px; }
      .class-body { padding: 0 6px 6px; }
    }
  `]
})
export class ProgrammeComponent {
  classService = inject(ClasseService);
  promotionService = inject(PromotionService);

  filter = signal<string>('ALL');
  expanded = signal<Set<string>>(new Set());

  branches = computed<PromotionBranch[]>(() => {
    const classes = this.classService.getClasses()();
    const promotions = this.promotionService.promotions();
    const filter = this.filter();
    const result: PromotionBranch[] = [];
    for (const p of promotions) {
      if (filter !== 'ALL' && filter !== p.id) continue;
      const list = classes.filter(c => c.promotionId === p.id);
      if (list.length) result.push({ id: p.id, label: p.name || p.label, status: p.status, classes: list });
    }
    if (filter === 'ALL' || filter === 'NONE') {
      const known = new Set(promotions.map(p => p.id));
      const orphans = classes.filter(c => !c.promotionId || !known.has(c.promotionId));
      if (orphans.length) result.push({ id: 'NONE', label: 'Sans promotion', status: null, classes: orphans });
    }
    return result;
  });

  toggle(classId: string): void {
    this.expanded.update(set => {
      const next = new Set(set);
      if (next.has(classId)) next.delete(classId); else next.add(classId);
      return next;
    });
  }
}
