/**
 * PrasaTek SpendFlow — Shared Configuration
 * Reuses the exact Firebase project and named Firestore database ID from the Android project.
 * Only public browser Firebase client identifiers are included here; zero admin keys or Gemini secrets.
 */

export const APP_META = {
  name: 'PrasaTek SpendFlow',
  tagline: 'Take Control of Your Money.',
  developer: 'Prasatek System Solutions',
  email: 'info@prasatek.lk',
  phone: '0719323239',
  website: 'https://www.prasatek.lk',
  androidPackage: 'com.aistudio.spendwise.krmvqx',
  version: '2.6.0'
};

export const FIREBASE_SDK_VERSION = '11.6.0';

// Shared Firebase project config matching app/google-services.json and firebase_applet_config.xml
export const FIREBASE_CONFIG = {
  apiKey: 'AIzaSyA9qqH6D6wgAUHnB2_vMRVMl8-xyNY9kVM',
  authDomain: 'spendwise-63ade.firebaseapp.com',
  projectId: 'spendwise-63ade',
  storageBucket: 'spendwise-63ade.firebasestorage.app',
  messagingSenderId: '338551950357'
};

// Exact named Firestore database used by the native Android app
export const FIRESTORE_DATABASE_ID = 'ai-studio-android-spendwis-faf74635-fc58-4c98-ab7b-446c75b101a1';

// Same-origin Vercel API base URL (zero backend secrets in client code)
export const API_BASE_URL = '';

export const DEFAULT_ACCOUNT_ID = 'acc_default_cash';
export const DEFAULT_PROFILE_ID = 'default_personal';
export const DEFAULT_BASE_CURRENCY = 'LKR';

export const SUPPORTED_CURRENCIES = [
  { code: 'LKR', name: 'Sri Lankan Rupee', symbol: 'Rs.', ratePerUsd: 295.0, decimals: 2, region: 'Sri Lanka' },
  { code: 'USD', name: 'US Dollar', symbol: '$', ratePerUsd: 1.0, decimals: 2, region: 'United States' },
  { code: 'EUR', name: 'Euro', symbol: '€', ratePerUsd: 0.92, decimals: 2, region: 'Eurozone' },
  { code: 'GBP', name: 'British Pound', symbol: '£', ratePerUsd: 0.79, decimals: 2, region: 'United Kingdom' },
  { code: 'INR', name: 'Indian Rupee', symbol: '₹', ratePerUsd: 84.5, decimals: 2, region: 'India' },
  { code: 'AUD', name: 'Australian Dollar', symbol: 'A$', ratePerUsd: 1.54, decimals: 2, region: 'Australia' },
  { code: 'CAD', name: 'Canadian Dollar', symbol: 'C$', ratePerUsd: 1.40, decimals: 2, region: 'Canada' },
  { code: 'JPY', name: 'Japanese Yen', symbol: '¥', ratePerUsd: 150.0, decimals: 0, region: 'Japan' },
  { code: 'SGD', name: 'Singapore Dollar', symbol: 'S$', ratePerUsd: 1.34, decimals: 2, region: 'Singapore' },
  { code: 'AED', name: 'UAE Dirham', symbol: 'AED', ratePerUsd: 3.67, decimals: 2, region: 'UAE' },
  { code: 'CHF', name: 'Swiss Franc', symbol: 'CHF', ratePerUsd: 0.88, decimals: 2, region: 'Switzerland' },
  { code: 'NZD', name: 'New Zealand Dollar', symbol: 'NZ$', ratePerUsd: 1.69, decimals: 2, region: 'New Zealand' },
  { code: 'CNY', name: 'Chinese Yuan', symbol: '¥', ratePerUsd: 7.24, decimals: 2, region: 'China' },
  { code: 'HKD', name: 'Hong Kong Dollar', symbol: 'HK$', ratePerUsd: 7.78, decimals: 2, region: 'Hong Kong' },
  { code: 'KRW', name: 'South Korean Won', symbol: '₩', ratePerUsd: 1395.0, decimals: 0, region: 'South Korea' },
  { code: 'MYR', name: 'Malaysian Ringgit', symbol: 'RM', ratePerUsd: 4.46, decimals: 2, region: 'Malaysia' },
  { code: 'THB', name: 'Thai Baht', symbol: '฿', ratePerUsd: 34.4, decimals: 2, region: 'Thailand' },
  { code: 'PHP', name: 'Philippine Peso', symbol: '₱', ratePerUsd: 58.6, decimals: 2, region: 'Philippines' },
  { code: 'IDR', name: 'Indonesian Rupiah', symbol: 'Rp', ratePerUsd: 15850.0, decimals: 0, region: 'Indonesia' },
  { code: 'ZAR', name: 'South African Rand', symbol: 'R', ratePerUsd: 18.1, decimals: 2, region: 'South Africa' },
  { code: 'BRL', name: 'Brazilian Real', symbol: 'R$', ratePerUsd: 5.82, decimals: 2, region: 'Brazil' },
  { code: 'MXN', name: 'Mexican Peso', symbol: 'MX$', ratePerUsd: 20.3, decimals: 2, region: 'Mexico' },
  { code: 'SEK', name: 'Swedish Krona', symbol: 'kr', ratePerUsd: 10.9, decimals: 2, region: 'Sweden' },
  { code: 'NOK', name: 'Norwegian Krone', symbol: 'kr', ratePerUsd: 11.1, decimals: 2, region: 'Norway' },
  { code: 'DKK', name: 'Danish Krone', symbol: 'kr', ratePerUsd: 6.89, decimals: 2, region: 'Denmark' },
  { code: 'PLN', name: 'Polish Zloty', symbol: 'zł', ratePerUsd: 4.06, decimals: 2, region: 'Poland' },
  { code: 'TRY', name: 'Turkish Lira', symbol: '₺', ratePerUsd: 34.6, decimals: 2, region: 'Turkey' },
  { code: 'SAR', name: 'Saudi Riyal', symbol: 'SAR', ratePerUsd: 3.75, decimals: 2, region: 'Saudi Arabia' },
  { code: 'QAR', name: 'Qatari Riyal', symbol: 'QAR', ratePerUsd: 3.64, decimals: 2, region: 'Qatar' },
  { code: 'BDT', name: 'Bangladeshi Taka', symbol: '৳', ratePerUsd: 119.5, decimals: 2, region: 'Bangladesh' },
  { code: 'PKR', name: 'Pakistani Rupee', symbol: 'Rs', ratePerUsd: 278.0, decimals: 2, region: 'Pakistan' }
];

export const CURRENCY_MAP = Object.fromEntries(SUPPORTED_CURRENCIES.map((c) => [c.code, c]));

export const DEFAULT_CATEGORIES = [
  { id: 'inc_salary', name: 'Salary', type: 'income', iconKey: 'payments', colorHex: '#10B981', custom: false },
  { id: 'inc_business', name: 'Business Income', type: 'income', iconKey: 'storefront', colorHex: '#059669', custom: false },
  { id: 'inc_freelance', name: 'Freelance Income', type: 'income', iconKey: 'laptop', colorHex: '#14B8A6', custom: false },
  { id: 'inc_investment', name: 'Investment Income', type: 'income', iconKey: 'trending_up', colorHex: '#F59E0B', custom: false },
  { id: 'inc_other', name: 'Other Income', type: 'income', iconKey: 'attach_money', colorHex: '#34D399', custom: false },
  { id: 'exp_food', name: 'Food', type: 'expense', iconKey: 'restaurant', colorHex: '#F59E0B', custom: false },
  { id: 'exp_transport', name: 'Transport', type: 'expense', iconKey: 'directions_car', colorHex: '#3B82F6', custom: false },
  { id: 'exp_shopping', name: 'Shopping', type: 'expense', iconKey: 'shopping_bag', colorHex: '#EC4899', custom: false },
  { id: 'exp_housing', name: 'Housing', type: 'expense', iconKey: 'home', colorHex: '#8B5CF6', custom: false },
  { id: 'exp_health', name: 'Health', type: 'expense', iconKey: 'medical_services', colorHex: '#EF4444', custom: false },
  { id: 'exp_education', name: 'Education', type: 'expense', iconKey: 'school', colorHex: '#06B6D4', custom: false },
  { id: 'exp_entertainment', name: 'Entertainment', type: 'expense', iconKey: 'movie', colorHex: '#F97316', custom: false },
  { id: 'exp_utilities', name: 'Utilities', type: 'expense', iconKey: 'bolt', colorHex: '#EAB308', custom: false },
  { id: 'exp_travel', name: 'Travel', type: 'expense', iconKey: 'flight', colorHex: '#6366F1', custom: false },
  { id: 'exp_subscriptions', name: 'Subscriptions', type: 'expense', iconKey: 'autorenew', colorHex: '#14B8A6', custom: false },
  { id: 'exp_other', name: 'Other', type: 'expense', iconKey: 'category', colorHex: '#64748B', custom: false }
];

export const ACCOUNT_TYPES = [
  { value: 'bank', label: 'Bank Account' },
  { value: 'savings', label: 'Savings Account' },
  { value: 'current', label: 'Current Account' },
  { value: 'cash_wallet', label: 'Cash Wallet' },
  { value: 'digital_wallet', label: 'Digital Wallet' },
  { value: 'paypal', label: 'PayPal' },
  { value: 'credit_card', label: 'Credit Card' },
  { value: 'custom', label: 'Custom Account' }
];

export const PROFILE_TYPES = [
  { value: 'personal', label: 'Personal' },
  { value: 'business', label: 'Business' },
  { value: 'family', label: 'Family' },
  { value: 'side_project', label: 'Side Project' }
];

export const FREQUENCIES = [
  { value: 'daily', label: 'Daily', days: 1 },
  { value: 'weekly', label: 'Weekly', days: 7 },
  { value: 'monthly', label: 'Monthly', days: 30 },
  { value: 'yearly', label: 'Yearly', days: 365 },
  { value: 'custom', label: 'Custom Days', days: 30 }
];

export const NET_WORTH_CATEGORIES = [
  { value: 'cash_bank', label: 'Cash & Bank', type: 'asset' },
  { value: 'investment', label: 'Investments', type: 'asset' },
  { value: 'property', label: 'Property & Vehicles', type: 'asset' },
  { value: 'receivable', label: 'Receivables', type: 'asset' },
  { value: 'other_asset', label: 'Other Assets', type: 'asset' },
  { value: 'loan', label: 'Loans & Mortgage', type: 'liability' },
  { value: 'credit_debt', label: 'Credit Card Balances', type: 'liability' },
  { value: 'other_liability', label: 'Other Liabilities', type: 'liability' }
];

export const CHART_COLORS = [
  '#10B981', '#F59E0B', '#3B82F6', '#EC4899', '#8B5CF6', '#06B6D4', '#F97316', '#14B8A6'
];

export const PAYMENT_METHODS = [
  'Card', 'Bank Transfer', 'Cash', 'Digital Wallet', 'Cheque', 'Other'
];

// Reference list of Android-supported bank alert apps (metadata only; listening runs exclusively on Android)
export const ANDROID_BANK_SOURCES = [
  { name: 'ComBank Digital', pkg: 'lk.combank.digital', region: 'Sri Lanka' },
  { name: 'Commercial Bank ePassbook', pkg: 'lk.combank.epassbook', region: 'Sri Lanka' },
  { name: 'BOC SmartPassbook', pkg: 'lk.boc.smartpassbook', region: 'Sri Lanka' },
  { name: 'Sampath Vishwa', pkg: 'lk.sampath.vishwa', region: 'Sri Lanka' },
  { name: 'HNB Digital Banking', pkg: 'lk.hnb.digital', region: 'Sri Lanka' },
  { name: 'FriMi', pkg: 'lk.frimi', region: 'Sri Lanka' },
  { name: 'PayPal', pkg: 'com.paypal.android.p2pmobile', region: 'Global' },
  { name: 'Google Pay', pkg: 'com.google.android.apps.nbu.paisa.user', region: 'Global' }
];
