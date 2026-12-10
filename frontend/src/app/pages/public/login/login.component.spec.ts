import { LoginComponent } from './login.component';

describe('LoginComponent.safeReturnUrl (retour après connexion)', () => {
  it('garde la page interne demandée (lien d\'un email, page protégée)', () => {
    expect(LoginComponent.safeReturnUrl('/app/learner/dashboard')).toBe('/app/learner/dashboard');
    expect(LoginComponent.safeReturnUrl('/app/matieres/abc?tab=quiz')).toBe('/app/matieres/abc?tab=quiz');
  });

  it('ignore les adresses externes et les pages de connexion ou d\'inscription', () => {
    for (const value of [null, '', 'https://exemple.com', '//exemple.com', '/\\exemple.com', 'app/dashboard',
      '/connexion', '/connexion?returnUrl=/app', '/inscription']) {
      expect(LoginComponent.safeReturnUrl(value)).toBeNull();
    }
  });
});
