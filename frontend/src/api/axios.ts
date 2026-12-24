import axios from 'axios';

const api = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || 'http://localhost:8082/api',
});

api.interceptors.request.use(
  (config) => {
    const token = localStorage.getItem('jwt_token');
    if (token && config.headers) {
      config.headers.Authorization = `Bearer ${token}`;
    }
    return config;
  },
  (error) => {
    return Promise.reject(error);
  }
);

api.interceptors.response.use(
  (response) => response,
  (error) => {
    const status = error?.response?.status;
    const url: string = error?.config?.url ?? '';
    const isCredentialRequest = url.includes('/auth/login') || url.includes('/auth/register');

    // An expired or invalid session cannot be recovered here: clear it and return to sign-in.
    if (status === 401 && !isCredentialRequest) {
      localStorage.removeItem('jwt_token');
      localStorage.removeItem('auth_user');
      localStorage.removeItem('boostup_current_project_id');
      if (!window.location.pathname.startsWith('/login')) {
        window.location.assign('/login');
      }
    }

    return Promise.reject(error);
  }
);

export default api;
