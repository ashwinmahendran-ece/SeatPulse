import axios from 'axios';
import { useAuthStore } from '../store/useAuthStore';
import type { SpringPage, Event, Seat, UserBooking } from '../types';

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || 'https://seatpulse.onrender.com';
const PUBLIC_AUTH_PATHS = ['/api/auth/login', '/api/auth/register'];

export const apiClient = axios.create({
  baseURL: API_BASE_URL,
  headers: { 'Content-Type': 'application/json' },
});

apiClient.interceptors.request.use((config) => {
  const url = config.url ?? '';
  const isPublicAuth = PUBLIC_AUTH_PATHS.some((path) => url.includes(path));

  if (isPublicAuth) {
    config.headers.delete('Authorization');
    return config;
  }

  const token = useAuthStore.getState().token || sessionStorage.getItem('seatpulse_jwt');
  if (token && token !== 'undefined' && token !== 'null') {
    config.headers.set('Authorization', `Bearer ${token}`);
  }
  return config;
});

apiClient.interceptors.response.use(
  (response) => response,
  (error) => {
    const url = error.config?.url ?? '';
    const isPublicAuth = PUBLIC_AUTH_PATHS.some((path) => url.includes(path));

    if (error.response?.status === 401 && !isPublicAuth) {
      console.error('401 Unauthorized. The backend rejected the token or blocked the request.');
      useAuthStore.getState().logout();
      sessionStorage.removeItem('seatpulse_jwt');
    }
    return Promise.reject(error);
  }
);

export const api = {
  user: {
    getMyBookings: async (): Promise<UserBooking[]> => {
      const response = await apiClient.get('/api/seat/me');
      return response.data;
    },
    cancelBooking: async (seatId: number): Promise<string> => {
      try {
        const response = await apiClient.post('/api/seat/cancel', null, { params: { seatId } });
        return response.data;
      } catch (err: any) {
        throw new Error(err.response?.data?.message || err.response?.data || 'Failed to cancel ticket.');
      }
    },
  },

  auth: {
    login: async (credentials: { emailId?: string; username?: string; password: string }): Promise<string> => {
      try {
        sessionStorage.removeItem('seatpulse_jwt');
        const identifier = credentials.emailId || credentials.username;

        const payload = {
          userName: identifier,
          emailId: identifier,
          password: credentials.password,
        };

        const response = await apiClient.post('/api/auth/login', payload);
        const actualToken = response.data?.token || response.data;

        if (!actualToken || typeof actualToken !== 'string') {
          throw new Error('Backend did not return a valid token string.');
        }

        sessionStorage.setItem('seatpulse_jwt', actualToken);
        return actualToken;
      } catch (err: any) {
        const status = err.response?.status;
        const backendMsg = err.response?.data?.message || (typeof err.response?.data === 'string' ? err.response.data : '');
        if (status === 403) {
          throw new Error(backendMsg || 'Login forbidden (403). Check CORS/auth filter configuration.');
        }
        throw new Error(backendMsg || 'Invalid email or password.');
      }
    },
    register: async (credentials: {
      username: string;
      emailId: string;
      password: string;
      mobileNumber: string;
    }): Promise<void> => {
      try {
        sessionStorage.removeItem('seatpulse_jwt');
        const payload = {
          userName: credentials.username,
          emailId: credentials.emailId,
          password: credentials.password,
          mobileNumber: credentials.mobileNumber,
        };
        await apiClient.post('/api/auth/register', payload);
      } catch (err: any) {
        throw new Error(err.response?.data?.message || err.response?.data || 'Registration failed.');
      }
    },
    logout: async (): Promise<void> => {
      try {
        await apiClient.post('/api/auth/logout');
      } catch (err) {
        console.error('Server logout failed or token already expired', err);
      } finally {
        sessionStorage.removeItem('seatpulse_jwt');
      }
    },
    sendForgotPasswordOtp: async (email: string): Promise<{ message: string }> => {
      try {
        const response = await apiClient.post('/api/auth/forgot-password/send-otp', { email });
        return response.data;
      } catch (err: any) {
        throw new Error(err.response?.data?.message || 'Failed to send OTP.');
      }
    },
    verifyOtp: async (email: string, otp: string): Promise<{ message: string }> => {
      try {
        const response = await apiClient.post('/api/auth/forgot-password/verify-otp', { email, otp });
        return response.data;
      } catch (err: any) {
        throw new Error(err.response?.data?.message || 'Invalid or expired OTP.');
      }
    },
    resetPassword: async (email: string, newPassword: string): Promise<{ message: string }> => {
      try {
        const response = await apiClient.post('/api/auth/forgot-password/reset', { email, newPassword });
        return response.data;
      } catch (err: any) {
        throw new Error(err.response?.data?.message || 'Failed to reset password.');
      }
    },
  },

  admin: {
    getStats: async (): Promise<{ totalEvents: number; activeBookings: number; totalRevenue: number; registeredUsers: number }> => {
      const response = await apiClient.get('/api/admin/stats');
      return response.data;
    },
    getMyEvents: async (): Promise<Event[]> => {
      const response = await apiClient.get('/api/events/admin/my-events');
      return response.data;
    },
    scanTicket: async (seatId: string): Promise<{ success?: string; error?: string }> => {
      try {
        const response = await apiClient.post('/api/admin/scan-ticket', null, { params: { seatId } });
        return response.data;
      } catch (err: any) {
        return err.response?.data || { error: 'Failed to communicate with server.' };
      }
    },
  },

  events: {
    getAll: async (category: string = '', pageNo: number = 0, pageSize: number = 100): Promise<SpringPage<Event> | null> => {
      try {
        const queryParams: Record<string, string | number> = {
          pageNo: pageNo || 0,
          pageSize: pageSize || 100,
          sortBy: 'eventStartTime',
        };
        if (category && category !== 'All') {
          queryParams.category = category;
        }
        const response = await apiClient.get<SpringPage<Event>>('/api/events/search', { params: queryParams });
        return response.data;
      } catch (err) {
        console.error('Failed to fetch events:', err);
        return null;
      }
    },
    create: async (eventData: Omit<Event, 'eventId'> & { totalSeats: number }): Promise<Event & { totalSeats?: number }> => {
      try {
        const response = await apiClient.post('/api/events/addEvent', eventData);
        return response.data;
      } catch (err: any) {
        throw new Error(err.response?.data?.message || 'Failed to create event.');
      }
    },
    saveSeatingPlan: async (eventId: number, seats: any[]): Promise<void> => {
      try {
        await apiClient.post(`/api/events/${eventId}/seats`, { seats });
      } catch (err: any) {
        throw new Error(err.response?.data?.message || err.response?.data || 'Failed to save seating plan.');
      }
    },
    cancelEvent: async (eventId: number): Promise<string> => {
      try {
        const response = await apiClient.post(`/api/events/${eventId}/cancel`);
        return response.data;
      } catch (err: any) {
        throw new Error(err.response?.data || 'Failed to cancel the event.');
      }
    },
  },

  seats: {
    getForEvent: async (eventId: number): Promise<Seat[]> => {
      const response = await apiClient.get<Seat[]>('/api/seat/available', { params: { eventId } });
      return response.data;
    },
    lock: async (seatId: number): Promise<Seat> => {
      try {
        const response = await apiClient.post<Seat>('/api/seat/lock', null, { params: { seatId } });
        return response.data;
      } catch {
        throw new Error('Failed to lock seat. It may have just been taken.');
      }
    },
  },

  payment: {
    createOrder: async (seatIds: number[], amount: number, idempotencyKey?: string): Promise<string> => {
      try {
        const response = await apiClient.post<{ orderId: string }>('/api/payment/create-order', null, {
          params: { seatIds: seatIds.join(','), amount },
          headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
        });
        return response.data.orderId;
      } catch {
        throw new Error('Failed to initialize payment gateway.');
      }
    },

    verifyPayment: async (
      paymentData: {
        razorpayOrderId: string;
        razorpayPaymentId: string;
        razorpaySignature: string;
      },
      idempotencyKey?: string
    ): Promise<void> => {
      try {
        await apiClient.post('/api/payment/verify', paymentData, {
          headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
        });
      } catch (err: any) {
        const msg =
          typeof err.response?.data === 'string'
            ? err.response.data
            : err.response?.data?.message || 'Payment verification failed on server.';
        throw new Error(msg);
      }
    },
  },
};