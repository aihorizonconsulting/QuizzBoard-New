import { Injectable, inject } from '@angular/core';
import { HttpClient, HttpParams } from '@angular/common/http';
import { firstValueFrom } from 'rxjs';
import { environment } from '../../../environments/environment';
import {
  ClassProgram,
  MySubject,
  SubjectDetail,
  SubjectForm,
  TeacherCandidate,
  UnitForm
} from '../models/pedagogy.model';

/**
 * Programme des classes (UE et matières) et affectation des matières aux enseignants.
 * Chaque appel attend la réponse du serveur, qui renvoie l'état à jour ; les erreurs sont propagées
 * (message lisible dans err.userFriendlyMessage) pour être affichées par l'écran appelant.
 */
@Injectable({ providedIn: 'root' })
export class PedagogyService {
  private http = inject(HttpClient);
  private readonly api = environment.apiUrl;

  // ---------------------------------------------------------------- Programme et UE

  program(classId: string): Promise<ClassProgram> {
    return firstValueFrom(this.http.get<ClassProgram>(`${this.api}/classes/${enc(classId)}/program`));
  }

  createUnit(classId: string, form: UnitForm): Promise<ClassProgram> {
    return firstValueFrom(this.http.post<ClassProgram>(`${this.api}/classes/${enc(classId)}/units`, form));
  }

  updateUnit(unitId: string, form: UnitForm): Promise<ClassProgram> {
    return firstValueFrom(this.http.put<ClassProgram>(`${this.api}/units/${enc(unitId)}`, form));
  }

  deleteUnit(unitId: string): Promise<ClassProgram> {
    return firstValueFrom(this.http.delete<ClassProgram>(`${this.api}/units/${enc(unitId)}`));
  }

  reorderUnits(classId: string, ids: string[]): Promise<ClassProgram> {
    return firstValueFrom(this.http.put<ClassProgram>(`${this.api}/classes/${enc(classId)}/units/order`, { ids }));
  }

  // ---------------------------------------------------------------- Matières

  createSubject(unitId: string, form: SubjectForm): Promise<ClassProgram> {
    return firstValueFrom(this.http.post<ClassProgram>(`${this.api}/units/${enc(unitId)}/subjects`, form));
  }

  updateSubject(subjectId: string, form: SubjectForm): Promise<ClassProgram> {
    return firstValueFrom(this.http.put<ClassProgram>(`${this.api}/subjects/${enc(subjectId)}`, form));
  }

  deleteSubject(subjectId: string): Promise<ClassProgram> {
    return firstValueFrom(this.http.delete<ClassProgram>(`${this.api}/subjects/${enc(subjectId)}`));
  }

  reorderSubjects(unitId: string, ids: string[]): Promise<ClassProgram> {
    return firstValueFrom(this.http.put<ClassProgram>(`${this.api}/units/${enc(unitId)}/subjects/order`, { ids }));
  }

  // ---------------------------------------------------------------- Enseignants

  searchTeachers(query: string): Promise<TeacherCandidate[]> {
    const params = new HttpParams().set('q', query);
    return firstValueFrom(this.http.get<TeacherCandidate[]>(`${this.api}/teachers/search`, { params }));
  }

  assignTeacher(subjectId: string, target: { userId?: string; email?: string }): Promise<ClassProgram> {
    return firstValueFrom(this.http.post<ClassProgram>(`${this.api}/subjects/${enc(subjectId)}/teachers`, target));
  }

  unassignTeacher(subjectId: string, email: string): Promise<ClassProgram> {
    const params = new HttpParams().set('email', email);
    return firstValueFrom(this.http.delete<ClassProgram>(`${this.api}/subjects/${enc(subjectId)}/teachers`, { params }));
  }

  // ---------------------------------------------------------------- Espace de l'enseignant affecté

  mySubjects(): Promise<MySubject[]> {
    return firstValueFrom(this.http.get<MySubject[]>(`${this.api}/subjects/mine`));
  }

  subject(subjectId: string): Promise<SubjectDetail> {
    return firstValueFrom(this.http.get<SubjectDetail>(`${this.api}/subjects/${enc(subjectId)}`));
  }

  attachQuiz(subjectId: string, quizId: string): Promise<SubjectDetail> {
    return firstValueFrom(this.http.put<SubjectDetail>(`${this.api}/subjects/${enc(subjectId)}/quizzes/${enc(quizId)}`, {}));
  }

  detachQuiz(subjectId: string, quizId: string): Promise<SubjectDetail> {
    return firstValueFrom(this.http.delete<SubjectDetail>(`${this.api}/subjects/${enc(subjectId)}/quizzes/${enc(quizId)}`));
  }

  attachCourse(subjectId: string, courseId: string): Promise<SubjectDetail> {
    return firstValueFrom(this.http.put<SubjectDetail>(`${this.api}/subjects/${enc(subjectId)}/courses/${enc(courseId)}`, {}));
  }

  detachCourse(subjectId: string, courseId: string): Promise<SubjectDetail> {
    return firstValueFrom(this.http.delete<SubjectDetail>(`${this.api}/subjects/${enc(subjectId)}/courses/${enc(courseId)}`));
  }
}

function enc(value: string): string {
  return encodeURIComponent(value);
}
