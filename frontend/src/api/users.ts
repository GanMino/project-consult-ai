import { http } from './http';
import type { UserProfile, UserRole, UserStatus } from './auth';

export interface CreateUserPayload {
  username: string;
  password: string;
  role: UserRole;
  dailyAskLimit?: number | null;
}

export async function listUsersApi(): Promise<UserProfile[]> {
  const { data } = await http.get<UserProfile[]>('/admin/users');
  return data;
}

export async function createUserApi(payload: CreateUserPayload): Promise<UserProfile> {
  const { data } = await http.post<UserProfile>('/admin/users', payload);
  return data;
}

export async function updateUserStatusApi(id: string, status: UserStatus): Promise<UserProfile> {
  const { data } = await http.patch<UserProfile>(`/admin/users/${id}/status`, { status });
  return data;
}

export async function updateUserQuotaApi(id: string, dailyAskLimit: number | null): Promise<UserProfile> {
  const { data } = await http.patch<UserProfile>(`/admin/users/${id}/quota`, { dailyAskLimit });
  return data;
}

export async function resetUserPasswordApi(id: string, newPassword: string): Promise<void> {
  await http.post(`/admin/users/${id}/reset-password`, { newPassword });
}
