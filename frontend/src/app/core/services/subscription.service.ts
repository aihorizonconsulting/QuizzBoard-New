import { Injectable, signal, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Router } from '@angular/router';
import { SubscriptionPlan, Invoice } from '../models/plan.model';
import { AuthService } from './auth.service';
import { ToastService } from './toast.service';
import { environment } from '../../../environments/environment';
import { firstValueFrom } from 'rxjs';

/** Forfaits payants : STARTER pour les formateurs, Apprenant Plus pour les élèves. */
export type PaidPlanId = 'STARTER' | 'LEARNER_PLUS';

export interface PaymentInitiateResponse {
  transactionId: string;
  reference: string;
  paymentMethod: string;
  amount: number;
  currency: string;
  checkoutUrl?: string;
  qrCodeUrl?: string;
  isSimulated?: boolean;
  message?: string;
}

const DEFAULT_PLANS: SubscriptionPlan[] = [
  {
    id: 'FREE',
    name: 'Formateur Free',
    badge: 'Découverte',
    priceFcfa: 0,
    priceUsd: 0,
    period: 'Mois',
    description: 'Idéal pour démarrer et tester les évaluations interactives avec vos élèves.',
    maxActiveQuizzes: 3,
    maxParticipantsPerLive: 25,
    maxCommunities: 1,
    aiGenerationsPerMonth: 5,
    features: [
      { text: 'Jusqu\'à 3 quiz interactifs actifs', included: true },
      { text: 'Sessions Live (jusqu\'à 25 apprenants)', included: true },
      { text: 'Génération IA basique (5/mois)', included: true },
      { text: 'Gestion de cohortes et classes', included: true },
      { text: 'Analytiques avancées & exports Excel', included: false },
      { text: 'Certificats personnalisés & QR Code', included: false }
    ],
    isPopular: false
  },
  {
    id: 'STARTER',
    name: 'Formateur Starter',
    badge: 'Recommandé',
    priceFcfa: 999,
    priceUsd: 2,
    period: 'Mois',
    description: 'Pour les enseignants et centres de formation exigeants cherchant une puissance illimitée.',
    maxActiveQuizzes: 9999,
    maxParticipantsPerLive: 300,
    maxCommunities: 10,
    aiGenerationsPerMonth: 100,
    features: [
      { text: 'Quiz et parcours pédagogiques illimités', included: true, highlight: true },
      { text: 'Sessions Live jusqu\'à 300 participants', included: true, highlight: true },
      { text: 'Génération IA : 100 par mois (Google Gemini)', included: true, highlight: true },
      { text: 'Certificats officiels infalsifiables avec QR Code', included: true },
      { text: 'Analytiques prédictives et exports détaillés', included: true },
      { text: 'Support prioritaire 24/7 par WhatsApp/Email', included: true }
    ],
    isPopular: true
  },
  {
    id: 'LEARNER_PLUS',
    name: 'Apprenant Plus',
    badge: 'Élève',
    priceFcfa: 200,
    priceUsd: 0.5,
    period: 'Mois',
    description: 'Perfectionnement par l’IA après chaque quiz raté, certificats et communautés d’entraide.',
    maxActiveQuizzes: 0,
    maxParticipantsPerLive: 0,
    maxCommunities: 9999,
    aiGenerationsPerMonth: 0,
    features: [
      { text: 'Perfectionnement : cours et quiz de remise à niveau générés par l’IA après un quiz raté', included: true, highlight: true },
      { text: 'Jusqu’à 10 cours par mois générés sur le thème ou la notion de votre choix, avec leur quiz', included: true, highlight: true },
      { text: 'Consultation et téléchargement de vos certificats', included: true, highlight: true },
      { text: 'Communautés d’entraide illimitées (1 avec le forfait gratuit)', included: true },
      { text: 'Accès renouvelable chaque mois', included: true },
      { text: 'Création de quiz professeur', included: false }
    ],
    isPopular: false
  }
];

/** Consommation du forfait calculée par le serveur (limite null = illimité). */
export interface PlanUsage {
  tier: 'FREE' | 'STARTER' | 'LEARNER_PLUS';
  subscriptionExpiresAt?: string | null;
  quizzesCreated: number;
  quizzesImported: number;
  quizzesLimit: number | null;
  communitiesCreated: number;
  communitiesLimit: number | null;
  aiGenerationsUsed: number;
  aiGenerationsLimit: number | null;
  liveParticipantsLimit: number;
}

@Injectable({
  providedIn: 'root'
})
export class SubscriptionService {
  private http = inject(HttpClient);
  private authService = inject(AuthService);
  private router = inject(Router);
  private toast = inject(ToastService);

  private plans = signal<SubscriptionPlan[]>(DEFAULT_PLANS);
  private invoices = signal<Invoice[]>([]);

  /** Forfait dont le guichet PayDunya est en cours d'ouverture (boutons d'abonnement en attente). */
  private checkoutPlan = signal<PaidPlanId | null>(null);
  readonly pendingCheckout = this.checkoutPlan.asReadonly();

  constructor() {
    this.loadInvoices();
    // Retour arrière depuis PayDunya : la page restaurée par le navigateur ne doit pas rester en attente
    window.addEventListener('pageshow', (event) => {
      if (event.persisted) this.checkoutPlan.set(null);
    });
  }

  /** Forfait payant proposé à l'utilisateur connecté selon son rôle. */
  paidPlanForCurrentUser(): PaidPlanId {
    return this.authService.isLearner() ? 'LEARNER_PLUS' : 'STARTER';
  }

  /**
   * Parcours direct vers le guichet PayDunya, sans page intermédiaire : la facture est créée par le
   * serveur (au prix fixé dans Admin > Paramètres) puis le navigateur quitte QuizzBoard pour PayDunya.
   * Retourne false si la redirection n'a pas pu démarrer (l'erreur est déjà affichée).
   */
  async goToCheckout(planId: PaidPlanId): Promise<boolean> {
    if (this.checkoutPlan()) return false;
    if (!this.authService.isAuthenticated()) {
      this.router.navigate(['/connexion']);
      return false;
    }

    this.checkoutPlan.set(planId);
    try {
      if (await this.subscribeToPlan(planId, 'PAYDUNYA')) {
        return true; // le bouton reste en attente jusqu'au départ vers PayDunya
      }
      this.toast.error('Impossible d\'ouvrir le paiement PayDunya. Veuillez réessayer dans un instant.');
    } catch (err) {
      this.toast.apiError(err, 'La connexion avec la passerelle PayDunya a échoué. Veuillez réessayer.');
    }
    this.checkoutPlan.set(null);
    return false;
  }

  getPlans() {
    return this.plans.asReadonly();
  }

  getInvoices() {
    return this.invoices.asReadonly();
  }

  async loadInvoices(): Promise<void> {
    // Les factures sont personnelles : rien à charger pour un visiteur non connecté (page Tarifs publique)
    if (!this.authService.getToken()) {
      this.invoices.set([]);
      return;
    }
    try {
      const response = await firstValueFrom(
        this.http.get<any>(`${environment.apiUrl}/payments/invoices`)
      );
      const serverInvoices = response?.data || response;
      if (serverInvoices && serverInvoices.length > 0) {
        const formatted: Invoice[] = serverInvoices.map((inv: any) => ({
          id: inv.id || inv.reference,
          reference: inv.reference || inv.id,
          date: inv.createdAt || new Date().toISOString(),
          planName: inv.planName,
          amountFcfa: inv.amountFcfa,
          amountUsd: inv.amountUsd,
          paymentMethod: inv.paymentMethod,
          status: inv.status,
          receiptUrl: inv.receiptUrl || '#'
        }));
        this.invoices.set(formatted);
      } else {
        this.invoices.set([]);
      }
    } catch {
      this.invoices.set([]);
    }
  }

  /** Quotas réellement appliqués par le serveur (les quiz importés de l'ancien QuizzBoard sont exclus). */
  async loadUsage(): Promise<PlanUsage | null> {
    try {
      const res = await firstValueFrom(this.http.get<any>(`${environment.apiUrl}/subscriptions/usage`));
      return (res?.data || res) as PlanUsage;
    } catch {
      return null;
    }
  }

  async subscribeToPlan(
    planId: 'FREE' | 'STARTER' | 'LEARNER_PLUS',
    method: 'PAYDUNYA' | 'WAVE' | 'ORANGE_MONEY' | 'STRIPE',
    phoneNumber?: string
  ): Promise<boolean> {
    if (planId === 'FREE') {
      await firstValueFrom(this.authService.updateSubscription('FREE'));
      return true;
    }

    try {
      // 1. Appeler l'endpoint backend d'initiation de paiement PayDunya / Wave / Orange Money
      const response = await firstValueFrom(
        this.http.post<any>(`${environment.apiUrl}/payments/initiate`, {
          paymentMethod: method,
          planId: planId,
          phoneNumber: phoneNumber
        })
      );
      const initRes: PaymentInitiateResponse = response?.data || response;

      // Si URL de redirection PayDunya ou autre passerelle fournie
      if (initRes.checkoutUrl) {
        window.location.href = initRes.checkoutUrl;
        return true;
      }

      return false;
    } catch (err) {
      console.warn('Erreur lors du paiement backend:', err);
      throw err;
    }
  }

  /**
   * Confirme un paiement PayDunya auprès du backend après redirection
   */
  async confirmPayDunyaPayment(token: string): Promise<any> {
    const response = await firstValueFrom(
      this.http.get<any>(`${environment.apiUrl}/payments/paydunya/confirm?token=${encodeURIComponent(token)}`)
    );

    const invoice = response?.data ?? response;
    if (invoice && (invoice.status === 'PAID' || invoice.id)) {
      // Le forfait est activé par le serveur à la confirmation : on recharge le profil réel
      await firstValueFrom(this.authService.loadCurrentUser()).catch(() => null);
      await this.loadInvoices();
      return invoice;
    }
    return invoice;
  }
}
