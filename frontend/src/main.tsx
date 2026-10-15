import { initializeRuntimeConfig } from './runtime-config';

initializeRuntimeConfig().then(() => import('./bootstrap'));
