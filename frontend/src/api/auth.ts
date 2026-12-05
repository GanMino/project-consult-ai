import { http } from './http';

export type UserRole = 'ADMIN' | 'USER';
export type UserStatus = 'ACTIVE' | 'DISABLED';

export interface UserProfile {
  id: string;
  username: string;
  role: UserRole;
  status: UserStatus;
  createdAt: string;
  dailyAskLimit?: number | null;
}

export interface LoginResponse {
  token: string;
  user: UserProfile;
}

export async function loginApi(username: string, password: string): Promise<LoginResponse> {
  const { data } = await http.post<LoginResponse>('/auth/login', { username, password });
  return data;
}

export async function fetchMeApi(): Promise<UserProfile> {
  const { data } = await http.get<UserProfile>('/auth/me');
  return data;
}

export async function changePasswordApi(oldPassword: string, newPassword: string): Promise<void> {
  await http.post('/auth/change-password', { oldPassword, newPassword });
}
