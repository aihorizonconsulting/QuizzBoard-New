import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Quiz } from '../models/quiz.model';
import { BackendLiveSession, LiveSessionService } from './live-session.service';

/** Ce que désigne un code saisi par un élève pour rejoindre une partie. */
export type JoinCodeResult =
  | { kind: 'live'; session: BackendLiveSession }
  | { kind: 'live-finished'; session: BackendLiveSession }
  | { kind: 'quiz'; quiz: Quiz }
  | { kind: 'not-found' }
  | { kind: 'network-error' };

export const JOIN_MESSAGES = {
  empty: 'Veuillez saisir le code PIN communiqué par votre enseignant.',
  finished: 'Ce Live est terminé. Demandez un nouveau code PIN à votre enseignant.',
  notFound: 'Aucun Live ne correspond à ce code. Vérifiez le code PIN affiché par votre enseignant.',
  network: 'Impossible de joindre QuizzBoard. Vérifiez votre connexion internet puis réessayez.'
} as const;

/**
 * Interprète le code saisi sur la page d'accueil ou dans la fenêtre « Rejoindre » : d'abord le PIN d'une
 * session Live (en salle d'attente, en cours ou terminée), puis le code de partage d'un quiz individuel.
 * Seul le serveur fait foi : un PIN n'ouvre jamais un quiz en dehors de sa session Live.
 */
@Injectable({
  providedIn: 'root'
})
export class JoinCodeService {
  private http = inject(HttpClient);
  private liveSessionService = inject(LiveSessionService);

  async resolve(code: string): Promise<JoinCodeResult> {
    const clean = (code || '').trim().replace(/\s+/g, '');
    if (!clean) {
      return { kind: 'not-found' };
    }

    try {
      const session = await this.liveSessionService.getBackendLiveSessionByPin(clean);
      return session.status === 'FINISHED' ? { kind: 'live-finished', session } : { kind: 'live', session };
    } catch (err) {
      if (!isNotFound(err)) {
        return { kind: 'network-error' };
      }
    }

    try {
      const response = await firstValueFrom(
        this.http.get<any>(`${environment.apiUrl}/quizzes/code/${encodeURIComponent(clean)}`)
      );
      const quiz: Quiz = response?.data ?? response;
      return quiz?.id ? { kind: 'quiz', quiz } : { kind: 'not-found' };
    } catch (err) {
      return isNotFound(err) ? { kind: 'not-found' } : { kind: 'network-error' };
    }
  }

  /** Message à afficher sous le champ du code, ou null quand le code permet de rejoindre. */
  errorFor(result: JoinCodeResult): string | null {
    switch (result.kind) {
      case 'live-finished': return JOIN_MESSAGES.finished;
      case 'not-found': return JOIN_MESSAGES.notFound;
      case 'network-error': return JOIN_MESSAGES.network;
      default: return null;
    }
  }
}

/** Le serveur a répondu « introuvable » (et non une panne réseau ou serveur). */
function isNotFound(err: unknown): boolean {
  return err instanceof HttpErrorResponse && (err.status === 404 || err.status === 400);
}
