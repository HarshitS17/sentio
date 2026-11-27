import type { Metadata } from 'next';
import './globals.css';

export const metadata: Metadata = {
  title: 'Sentio',
  description: 'Sentio financial news and securities research workspace',
};

export default function RootLayout({ children }: Readonly<{ children: React.ReactNode }>) {
  return (
    <html lang="en" className="dark">
      <body className="antialiased font-sans">{children}</body>
    </html>
  );
}
