import { Question } from './quiz.model';

export interface RemedialChapter {
  order: number;
  title: string;
  summary: string;
  content: string;
  estimatedMinutes: number;
}

export type RemedialStatus = 'PENDING' | 'GENERATING' | 'READY' | 'FAILED';

/** QUIZ : préparé après un quiz réussi à moins de 70 % ; THEME : cours demandé sur un thème ou une notion. */
export type RemedialOrigin = 'QUIZ' | 'THEME';

/** Parcours de perfectionnement : mini-cours et quiz d'entraînement préparés par l'IA. */
export interface RemedialPack {
  id: string;
  quizId: string;
  quizTitle: string;
  scorePercent: number;
  missedCount: number;
  status: RemedialStatus;
  /** Sans abonnement Apprenant Plus : ni notions détaillées ni contenu. */
  locked: boolean;
  failureReason?: string | null;
  bestPracticeScore?: number | null;
  lastPracticeScore?: number | null;
  practiceAttempts: number;
  /** Meilleur score d'entraînement d'au moins 70 %. */
  mastered: boolean;
  origin: RemedialOrigin;
  /** Numéros des chapitres déjà lus. */
  readChapters: number[];
  createdAt: string;
  updatedAt: string;
  readyAt?: string | null;
  missedNotions: string[];
  content?: { chapters: RemedialChapter[]; questions: Question[] } | null;
}

/** Cours demandés ce mois-ci (quota Apprenant Plus). */
export interface RemedialQuota {
  plus: boolean;
  used: number;
  limit: number;
  remaining: number;
}
