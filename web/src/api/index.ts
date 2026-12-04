import { accountsApi } from './accounts';
import { petApi } from './pet';

export * from './accountTypes';
export * from './petTypes';
export { qqAvatarUrl } from './client';

export const api = {
  ...accountsApi,
  ...petApi,
};
