import express from 'express';
import { createServer as createViteServer } from 'vite';
import { GoogleGenAI, ThinkingLevel } from '@google/genai';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const PORT = Number(process.env.PORT || 3000);
const isProduction = process.env.NODE_ENV === 'production';

function getGeminiClient(): GoogleGenAI | null {
  const apiKey = process.env.GEMINI_API_KEY?.trim();
  if (!apiKey) return null;
  return new GoogleGenAI({
    apiKey,
    httpOptions: {
      headers: {
        'User-Agent': 'aistudio-build',
      },
    },
  });
}

function stripJsonFence(value: string): string {
  const s = value.trim();
  if (s.startsWith('```')) {
    const first = s.indexOf('\n');
    const last = s.lastIndexOf('```');
    if (first >= 0 && last > first) return s.slice(first + 1, last).trim();
  }
  const start = s.indexOf('{');
  const end = s.lastIndexOf('}');
  if (start >= 0 && end > start) return s.slice(start, end + 1);
  return s;
}

async function startServer() {
  const app = express();
  app.use(express.json({ limit: '10mb' }));

  app.get('/api/health', (_req, res) => {
    res.json({ ok: true, app: 'CLG MATE', version: '2.5.0' });
  });

  app.post('/api/gemini/assistant', async (req, res) => {
    try {
      const { prompt, context } = req.body ?? {};
      if (typeof prompt !== 'string' || !prompt.trim()) {
        return res.status(400).json({ error: 'Please write a command or question for Gemini.' });
      }
      const ai = getGeminiClient();
      if (!ai) {
        return res.status(503).json({
          error: 'Gemini API key is not configured in server environment (GEMINI_API_KEY).',
        });
      }

      const systemPrompt =
        'You are the in-app assistant for CLG MATE, a college routine and attendance app. ' +
        'Read CURRENT APP CONTEXT carefully. Never invent class names, days, dates, times, or attendance marks. ' +
        'The app applies proposed actions ONLY after the user reviews and confirms them. ' +
        'Supported action objects in actions array: ' +
        '{"type":"add_class","day":"Monday","date":"","start_time":"09:00","end_time":"10:00","subject":"Subject","teacher":"","room":""}, ' +
        '{"type":"update_class","match_class_id":123,"day":"Monday","match_subject":"","start_time":"09:00","end_time":"10:00","subject":"","teacher":"","room":"","new_day":""}, ' +
        '{"type":"set_period_duration","day":"Monday","duration_minutes":50}, ' +
        '{"type":"shift_day_times","day":"Monday","offset_minutes":30}, ' +
        '{"type":"mark_attendance","date":"YYYY-MM-DD","match_class_id":123,"match_subject":"","status":"attended"}, ' +
        '{"type":"clear_attendance","date":"YYYY-MM-DD","match_class_id":123,"match_subject":""}, ' +
        '{"type":"set_holiday","date":"YYYY-MM-DD","note":"College holiday"}, ' +
        '{"type":"clear_holiday","date":"YYYY-MM-DD"}, ' +
        '{"type":"cancel_class","date":"YYYY-MM-DD","match_class_id":123,"match_subject":""}, ' +
        '{"type":"restore_class","date":"YYYY-MM-DD","match_class_id":123,"match_subject":""}, ' +
        '{"type":"add_note","title":"Title","body":"Body","date":"YYYY-MM-DD","subject":""}, ' +
        '{"type":"set_attendance_goal","percentage":75}, ' +
        '{"type":"set_student_group","group":"D"}. ' +
        'Never mark attendance for future dates. Never propose permanent class deletion. ' +
        'Return ONLY valid JSON: {"reply":"short helpful response","actions":[]}.';

      const response = await ai.models.generateContent({
        model: 'gemini-4-hydrogen',
        contents: `${systemPrompt}\n\nCURRENT APP CONTEXT:\n${JSON.stringify(context ?? {})}\n\nUSER REQUEST:\n${prompt.trim()}`,
        config: {
          responseMimeType: 'application/json',
          thinkingConfig: { thinkingLevel: ThinkingLevel.LOW },
        },
      });

      const raw = stripJsonFence(response.text ?? '');
      const parsed = JSON.parse(raw);
      return res.json({
        reply: typeof parsed.reply === 'string' ? parsed.reply : 'I reviewed your request.',
        actions: Array.isArray(parsed.actions) ? parsed.actions : [],
      });
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Gemini request failed.';
      return res.status(502).json({ error: message });
    }
  });

  app.post('/api/gemini/scan-routine', async (req, res) => {
    try {
      const { imageBase64, mimeType, studentGroup } = req.body ?? {};
      if (typeof imageBase64 !== 'string' || !imageBase64.trim()) {
        return res.status(400).json({ error: 'Please select a timetable image.' });
      }
      const ai = getGeminiClient();
      if (!ai) {
        return res.status(503).json({
          error: 'Gemini API key is not configured in server environment (GEMINI_API_KEY).',
        });
      }
      const group = ['A', 'B', 'C', 'D'].includes(String(studentGroup).toUpperCase())
        ? String(studentGroup).toUpperCase()
        : 'D';

      const prompt =
        `Read this college class timetable image for a student in PRACTICAL GROUP ${group}. ` +
        `Extract all common theory/tutorial/library/mentorship classes, and for practical/lab rows include ONLY Group ${group}. ` +
        `Return ONLY valid JSON shaped as {"classes":[{"day":"Monday","date":"","start_time":"09:00","end_time":"10:00","subject":"Subject","teacher":"","room":""}]}. ` +
        `Use English weekday names (Sunday..Saturday) and 24-hour HH:mm times. Omit breaks and unreadable rows.`;

      const response = await ai.models.generateContent({
        model: 'gemini-4-hydrogen',
        contents: {
          parts: [
            { text: prompt },
            {
              inlineData: {
                mimeType: typeof mimeType === 'string' && mimeType ? mimeType : 'image/jpeg',
                data: imageBase64,
              },
            },
          ],
        },
        config: {
          responseMimeType: 'application/json',
          thinkingConfig: { thinkingLevel: ThinkingLevel.LOW },
        },
      });

      const raw = stripJsonFence(response.text ?? '');
      const parsed = JSON.parse(raw);
      const classes = Array.isArray(parsed.classes) ? parsed.classes : [];
      return res.json({ classes });
    } catch (error) {
      const message = error instanceof Error ? error.message : 'Routine scan failed.';
      return res.status(502).json({ error: message });
    }
  });

  if (!isProduction) {
    const vite = await createViteServer({
      server: { middlewareMode: true, hmr: false },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.join(__dirname, 'dist');
    app.use(express.static(distDir));
    app.get('/{*splat}', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`CLG MATE v2.5.0 listening on http://0.0.0.0:${PORT}`);
  });
}

startServer().catch((err) => {
  console.error('Failed to start CLG MATE server:', err);
  process.exit(1);
});
