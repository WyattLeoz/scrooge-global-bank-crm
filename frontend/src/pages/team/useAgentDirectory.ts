import { useQuery } from '@tanstack/react-query';
import type { CrmUser } from '@/api/types';
import { userManagement } from '@/api/userManagement';

/** Read every directory page; receiving Agents must not disappear after the first 100 users. */
export function useAgentDirectory() {
  return useQuery({
    queryKey: ['users', 'handover-directory'],
    queryFn: async () => {
      const users: CrmUser[] = [];
      for (let page = 0; ; page++) {
        const result = await userManagement.listUsers(page, 100);
        users.push(...result.items);
        if (users.length >= result.totalItems || result.items.length === 0) return users;
      }
    },
  });
}
