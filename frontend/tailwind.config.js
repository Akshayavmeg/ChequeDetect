/** @type {import('tailwindcss').Config} */
export default {
  content: ['./index.html', './src/**/*.{js,ts,jsx,tsx}'],
  theme: {
    extend: {
      fontFamily: {
        serif: ['Georgia', 'Cambria', 'Times New Roman', 'serif'],
        sans: ['Inter', '-apple-system', 'Segoe UI', 'system-ui', 'sans-serif'],
      },
      colors: {
        primary: { DEFAULT: '#0B2447', hover: '#0F2F5C', deep: '#071A33' },
        secondary: { DEFAULT: '#1D5FC2', hover: '#174DA0' },
        accent: { light: '#E8F0FC' },
        surface: { DEFAULT: '#FFFFFF', subtle: '#F4F7FB' },
        border: { DEFAULT: '#E3EAF3', strong: '#C7D4E3' },
        text: { primary: '#0F1B2D', secondary: '#5B6B82', onPrimary: '#FFFFFF' },
        success: { DEFAULT: '#15803D', bg: '#E7F6EC' },
        warning: { DEFAULT: '#B45309', bg: '#FDF1DC' },
        danger: { DEFAULT: '#B91C1C', bg: '#FBE9E9' },
      },
      borderRadius: { sm: '8px', md: '14px', lg: '18px', pill: '999px' },
      boxShadow: {
        card: '0 1px 2px rgba(15,27,45,0.04), 0 1px 8px rgba(15,27,45,0.06)',
        'card-hover': '0 2px 4px rgba(15,27,45,0.06), 0 4px 16px rgba(15,27,45,0.08)',
      },
    },
  },
  plugins: [],
}
