import type { Metadata } from 'next';
import { Inter, Plus_Jakarta_Sans, Source_Code_Pro } from 'next/font/google';
import './globals.css';
import { FlixisxProvider } from '@/context/FlixisxContext';

const inter = Inter({ subsets: ['latin'], variable: '--font-inter' });
const jakarta = Plus_Jakarta_Sans({ subsets: ['latin'], weight: ['600', '700'], variable: '--font-jakarta' });
const mono = Source_Code_Pro({ subsets: ['latin'], weight: ['500'], variable: '--font-mono' });

export const metadata: Metadata = {
  title: 'Flixisx — Personal Cloud Media & YouTube Player',
  description: 'Stream your uploaded music, Google Drive movies, playlists, and YouTube Music in one place.',
  icons: {
    icon: [
      { url: '/favicon.ico' },
      { url: '/favicon.svg', type: 'image/svg+xml' },
    ],
  },
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en" className={`${inter.variable} ${jakarta.variable} ${mono.variable} dark`}>
      <body className="min-h-screen bg-[#0d0b14] text-[#f4f1fa] selection:bg-[#2dd4bf]/20 selection:text-[#f4f1fa]">
        <FlixisxProvider>{children}</FlixisxProvider>
      </body>
    </html>
  );
}
