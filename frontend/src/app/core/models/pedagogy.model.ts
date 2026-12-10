/** Gestion pédagogique : Promotion → Classe → UE → Matières, affectation des matières aux enseignants. */

/** Enseignant affecté. registered = false : invité par email, pas encore inscrit comme formateur. */
export interface SubjectTeacher {
  userId: string | null;
  name: string;
  email: string;
  avatarUrl?: string | null;
  registered: boolean;
}

export interface ProgramSubject {
  id: string;
  unitId: string;
  classId: string;
  title: string;
  coefficient: number | null;
  hours: number | null;
  position: number;
  teachers: SubjectTeacher[];
  quizzesCount: number;
  coursesCount: number;
  /** L'utilisateur connecté est affecté à cette matière. */
  mine: boolean;
  /** Quiz rattachés (tout quiz assigné à la classe est dans au moins une matière). */
  quizIds: string[];
  /** Matière par défaut de la classe (« UE par défaut ») : reçoit les quiz assignés sans choix de matière. */
  defaultSubject: boolean;
}

export interface TeachingUnit {
  id: string;
  classId: string;
  code: string | null;
  title: string;
  credits: number | null;
  coefficient: number | null;
  position: number;
  subjects: ProgramSubject[];
  hours: number;
}

export interface ProgramTotals {
  units: number;
  subjects: number;
  credits: number;
  hours: number;
}

export interface ClassProgram {
  classId: string;
  className: string;
  classCode: string;
  promotionId: string | null;
  promotionLabel: string | null;
  ownerName: string;
  /** Propriétaire de la classe (ou administrateur) : gère UE, matières et affectations. */
  canManage: boolean;
  units: TeachingUnit[];
  totals: ProgramTotals;
}

export interface UnitForm {
  code?: string;
  title?: string;
  credits?: number | null;
  coefficient?: number | null;
}

export interface SubjectForm {
  title?: string;
  coefficient?: number | null;
  hours?: number | null;
  unitId?: string;
}

export interface TeacherCandidate {
  userId: string;
  name: string;
  maskedEmail: string;
  avatarUrl?: string | null;
}

export interface MySubject {
  id: string;
  title: string;
  coefficient: number | null;
  hours: number | null;
  unitCode: string | null;
  unitTitle: string;
  classId: string;
  className: string;
  classCode: string;
  classColor?: string | null;
  promotionLabel: string | null;
  ownerName: string;
  studentsCount: number;
  quizzesCount: number;
  coursesCount: number;
}

export interface SubjectQuiz {
  id: string;
  title: string;
  category?: string;
  questionsCount: number;
  creatorName?: string;
  mine: boolean;
  participationsCount: number;
  averageScorePercent: number;
}

export interface SubjectCourse {
  id: string;
  title: string;
  category?: string;
  coverImage?: string | null;
  chaptersCount: number;
  creatorName?: string;
  mine: boolean;
}

export interface SubjectStudentResult {
  id: string;
  prenom: string;
  nom: string;
  email: string;
  avatarUrl?: string | null;
  quizzesCompletedCount: number;
  quizzesCount: number;
  averageScorePercent: number;
}

export interface SubjectDetail {
  subject: ProgramSubject;
  unitCode: string | null;
  unitTitle: string;
  classId: string;
  className: string;
  classCode: string;
  promotionLabel: string | null;
  ownerName: string;
  canManage: boolean;
  canLaunchLive: boolean;
  quizzes: SubjectQuiz[];
  courses: SubjectCourse[];
  students: SubjectStudentResult[];
}
