import type { CapacitorConfig } from '@capacitor/cli';

const config: CapacitorConfig = {
  appId: 'com.autosinin.app',
  appName: 'AutoSinin',
  webDir: 'dist',
  ios: {
    contentInset: 'never',
  },
  plugins: {
    CapacitorHttp: {
      enabled: true,
    },
    SplashScreen: {
      launchShowDuration: 300,
      launchAutoHide: true,
      fadeOutDuration: 200,
      backgroundColor: '#f5f5f7',
      showSpinner: false,
    },
  },
};

export default config;
