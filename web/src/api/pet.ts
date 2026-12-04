import {
  authHeaders,
  extractErrorMessage,
  isNativeShell,
  parseResponseBody,
  postJson,
  putJson,
  request,
  resolveApiUrl,
} from './client';
import type { RunAcceptedDto } from './accountTypes';
import type {
  PetActionResponseDto,
  PetAdSweepProgressDto,
  PetCatalogSnapshotDto,
  PetConfigDto,
  PetDryRunDto,
  PetFriendRefDto,
  PetOverviewDto,
  PetSparkSnapshotDto,
} from './petTypes';

const petPath = (uin: string, suffix = '') =>
  `/api/accounts/${encodeURIComponent(uin)}/pet${suffix}`;

const petOverviewCache = new Map<string, { etag: string; data: PetOverviewDto }>();

async function fetchPetOverviewConditional(uin: string): Promise<PetOverviewDto> {
  const path = petPath(uin);
  if (isNativeShell()) {
    return request<PetOverviewDto>(path);
  }
  const cached = petOverviewCache.get(uin);
  const headers = authHeaders();
  if (cached?.etag) {
    headers.set('If-None-Match', cached.etag);
  }
  try {
    const res = await fetch(resolveApiUrl(path), { headers, cache: 'no-store' });
    if (res.status === 304 && cached) {
      return cached.data;
    }
    const data = await parseResponseBody(res);
    if (!res.ok) {
      throw new Error(extractErrorMessage(data, res.status));
    }
    const dto = data as PetOverviewDto;
    const etag = res.headers.get('ETag');
    if (etag) {
      if (petOverviewCache.size >= 32 && !petOverviewCache.has(uin)) {
        const oldest = petOverviewCache.keys().next().value;
        if (oldest !== undefined) petOverviewCache.delete(oldest);
      }
      petOverviewCache.set(uin, { etag, data: dto });
    }
    return dto;
  } catch {
    return request<PetOverviewDto>(path);
  }
}

export const petApi = {
  petOverview: (uin: string) => fetchPetOverviewConditional(uin),
  petRun: (uin: string) => postJson<RunAcceptedDto>(petPath(uin, '/run')),
  petRecall: (uin: string) => postJson<PetOverviewDto>(petPath(uin, '/recall')),
  petPk: (uin: string) => postJson<PetOverviewDto>(petPath(uin, '/pk')),
  petDismissAlert: (uin: string, id: string) =>
    postJson<PetOverviewDto>(petPath(uin, '/alerts/dismiss'), { id }),
  petSaveFriendMeta: (
    uin: string,
    friends: { uin: string; nick?: string; petId?: string; remark: string; group: string }[],
  ) => putJson<PetFriendRefDto[]>(petPath(uin, '/friends/meta'), { friends }),
  petRefreshCatalog: (uin: string) =>
    postJson<PetCatalogSnapshotDto>(petPath(uin, '/catalog/refresh')),
  petPause: (uin: string, minutes: number, reason = '') =>
    postJson<PetOverviewDto>(petPath(uin, '/pause'), { minutes, reason }),
  petFriends: (uin: string, refresh = false) =>
    request<PetFriendRefDto[]>(petPath(uin, `/friends${refresh ? '?refresh=1' : ''}`)),
  petPokeSparkBatch: (uin: string, uins: string[]) =>
    postJson<{ ok: boolean; count: number }>(petPath(uin, '/spark/poke-batch'), { uins }),
  petPokeSpark: (uin: string, target: string) =>
    postJson<PetOverviewDto>(petPath(uin, '/spark/poke'), { uin: target }),
  petUnblockPk: (uin: string, target?: string) =>
    postJson<PetOverviewDto>(petPath(uin, '/pk/unblock'), target ? { uin: target } : {}),
  petPlan: (uin: string) => request<PetDryRunDto>(petPath(uin, '/plan')),
  petCare: (uin: string) => postJson<PetActionResponseDto>(petPath(uin, '/care')),
  petResetCare: (uin: string) => postJson<PetOverviewDto>(petPath(uin, '/care/reset')),
  petResetSchedule: (uin: string) => postJson<PetOverviewDto>(petPath(uin, '/schedule/reset')),
  petCancelHire: (uin: string, petId = '') =>
    postJson<PetActionResponseDto>(petPath(uin, '/hire/cancel'), petId ? { petId } : {}),
  petRefreshSparks: (uin: string) =>
    postJson<PetSparkSnapshotDto[]>(petPath(uin, '/spark/refresh')),
  petClaimCoinBags: (uin: string) =>
    postJson<PetActionResponseDto>(petPath(uin, '/coinbag/claim')),
  petClaimMail: (uin: string) => postJson<PetActionResponseDto>(petPath(uin, '/mail/claim')),
  petClaimAdGift: (uin: string) => postJson<PetActionResponseDto>(petPath(uin, '/ad/gift')),
  petAdSweepStatus: (uin: string) =>
    request<PetAdSweepProgressDto>(petPath(uin, '/ad/sweep/status')),
  petAdSweepStart: (uin: string, opts?: { max?: number; kind?: 'work' | 'all' }) =>
    postJson<PetActionResponseDto>(petPath(uin, '/ad/sweep/start'), opts ?? {}),
  petAdSweepStop: (uin: string) =>
    postJson<PetActionResponseDto>(petPath(uin, '/ad/sweep/stop')),
  setPetConfig: (uin: string, config: PetConfigDto) =>
    putJson<PetConfigDto>(petPath(uin, '/config'), config),
};
