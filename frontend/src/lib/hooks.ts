import { t } from './i18n';
import { useQuery } from '@tanstack/react-query';
import { ApiError, get } from './api';
import type { Currency, Me, UserSummary } from './types';

export function useMe() {
  return useQuery<Me | null>({
    queryKey: ['me'],
    queryFn: async () => {
      try {
        return await get<Me>('/api/me');
      } catch (e) {
        if (e instanceof ApiError && e.status === 401) return null;
        throw e;
      }
    },
    staleTime: 60_000,
  });
}

export function useCurrencies() {
  const q = useQuery<Currency[]>({ queryKey: ['currencies'], queryFn: () => get('/api/meta/currencies'), staleTime: Infinity });
  const list = q.data ?? [];
  const digits = (code: string) => list.find((c) => c.code === code)?.digits ?? 2;
  return { list, digits };
}

export function nameOf(people: UserSummary[], id: string, meId?: string): string {
  if (meId && id === meId) return t('You');
  return people.find((p) => p.id === id)?.displayName ?? 'Someone';
}
