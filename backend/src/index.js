import express from 'express';
import helmet from 'helmet';
import path from 'node:path';
import fs from 'node:fs';
import { fileURLToPath } from 'node:url';
import { config, assertConfig } from './config.js';
import { pool, q } from './db.js';
import { migrate } from './migrate.js';
import { HttpError } from './util.js';
import { authRouter, meRouter } from './routes/auth.js';
import { carsRouter } from './routes/cars.js';
import { customersRouter } from './routes/customers.js';
import { ownerRouter, configRouter } from './routes/owner.js';
import { publicRouter, findCar, countScan } from './routes/public.js';
import { initFcm } from './services/fcm.js';
import { startTelegramPolling, stopTelegram } from './services/telegram.js';
import { startWorker, stopWorker, acknowledgeFromTelegram } from './services/alerts.js';
import { cleanupChallenges } from './services/pow.js';

const publicDir = path.join(path.dirname(fileURLToPath(import.meta.url)), '..', 'public');
const page = (name) => fs.readFileSync(path.join(publicDir, name), 'utf8');

export function buildApp() {
  const app = express();
  app.set('trust proxy', config.trustProxy ? 1 : false);
  app.disable('x-powered-by');
  app.use(helmet({
    contentSecurityPolicy: { directives: { defaultSrc: ["'self'"], scriptSrc: ["'self'"], styleSrc: ["'self'", "'unsafe-inline'"], imgSrc: ["'self'", 'data:'], connectSrc: ["'self'"] } },
    crossOriginEmbedderPolicy: false,
  }));
  app.use(express.json({ limit: '20kb' }));

  app.get('/health', async (_req, res) => {
    try { await q('SELECT 1'); res.json({ ok: true }); } catch { res.status(503).json({ ok: false }); }
  });

  app.use('/api/config', configRouter);
  app.use('/api/auth', authRouter);
  app.use('/api/me', meRouter);
  app.use('/api/cars', carsRouter);
  app.use('/api/customers', customersRouter);
  app.use('/api/public', publicRouter);
  app.use('/api', ownerRouter);

  // Public pages
  const scanHtml = page('scan.html'), ackHtml = page('ack.html'), homeHtml = page('index.html');
  app.get('/', (_req, res) => res.type('html').send(homeHtml));
  app.get('/c/:code', async (req, res, next) => {
    try {
      const car = await findCar(req.params.code);
      if (car?.active) countScan(car, req.ip).catch(() => {});
      res.set('Cache-Control', 'no-store').set('Referrer-Policy', 'no-referrer').type('html').send(scanHtml);
    } catch (e) { next(e); }
  });
  app.get('/ack/:token', (_req, res) => res.set('Cache-Control', 'no-store').set('Referrer-Policy', 'no-referrer').type('html').send(ackHtml));
  app.use('/static', express.static(path.join(publicDir, 'static'), { maxAge: '7d', immutable: false }));

  app.use('/api', (_req, _res, next) => next(new HttpError(404, 'not_found', 'Not found')));
  // eslint-disable-next-line no-unused-vars
  app.use((err, _req, res, _next) => {
    if (err.type === 'entity.parse.failed') err = new HttpError(400, 'bad_json', 'Invalid JSON');
    const status = err.status || 500;
    if (status >= 500) console.error('[error]', err);
    res.status(status).json({ error: err.code || 'server_error', message: status >= 500 ? 'Server error' : err.message });
  });
  return app;
}

async function main() {
  assertConfig();
  await migrate();
  await initFcm();
  const app = buildApp();
  const server = app.listen(config.port, () => console.log(`[http] CarAlert listening on :${config.port} (${config.publicBaseUrl})`));
  await startWorker();
  startTelegramPolling(acknowledgeFromTelegram);
  const cleanup = setInterval(() => cleanupChallenges().catch(() => {}), 10 * 60 * 1000);
  const shutdown = () => {
    console.log('[http] shutting down');
    clearInterval(cleanup); stopWorker(); stopTelegram();
    server.close(() => pool.end().then(() => process.exit(0)));
    setTimeout(() => process.exit(0), 5000).unref();
  };
  process.on('SIGTERM', shutdown);
  process.on('SIGINT', shutdown);
}

if (process.argv[1] === fileURLToPath(import.meta.url)) main().catch((e) => { console.error(e); process.exit(1); });
