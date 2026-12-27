import { ADMIN_HOME } from '../../features/auth/returnAddress';

/** The first page of the admin area has another name than that of the storefront. */
export function homeLabel(homeTo: string): string {
  return homeTo === ADMIN_HOME ? 'Genel bakışa dön' : 'Ana sayfaya dön';
}
