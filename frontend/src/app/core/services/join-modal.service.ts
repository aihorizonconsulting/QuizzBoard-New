import { Injectable, signal } from '@angular/core';

@Injectable({
  providedIn: 'root'
})
export class JoinModalService {
  private _isOpen = signal<boolean>(false);
  public isOpen = this._isOpen.asReadonly();

  /** Code déjà saisi ailleurs (barre PIN de la page d'accueil) : la fenêtre s'ouvre avec ce code. */
  private _prefilledCode = signal<string>('');
  public prefilledCode = this._prefilledCode.asReadonly();

  open(code = '') {
    this._prefilledCode.set(code.trim());
    this._isOpen.set(true);
  }

  close() {
    this._isOpen.set(false);
  }
}
