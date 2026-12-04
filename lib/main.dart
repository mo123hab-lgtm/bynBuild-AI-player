import 'dart:async';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';

void main() => runApp(const GameAiApp());

class GameAiApp extends StatelessWidget {
  const GameAiApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
        debugShowCheckedModeBanner: false,
        title: 'لاعبي الذكي',
        theme: ThemeData(
            useMaterial3: true,
            colorSchemeSeed: const Color(0xFF6C5CE7),
            brightness: Brightness.dark),
        builder: (c, child) =>
            Directionality(textDirection: TextDirection.rtl, child: child!),
        home: const Home(),
      );
}

class Home extends StatefulWidget {
  const Home({super.key});
  @override
  State<Home> createState() => _HomeState();
}

class _HomeState extends State<Home> with WidgetsBindingObserver {
  static const ch = MethodChannel('game_ai');
  static const defModel = {'gemini': 'gemini-3.8-flash', 'claude': 'claude-haiku-5-5'};
  final key = TextEditingController();
  final model = TextEditingController();
  final goal = TextEditingController();
  String provider = 'gemini';
  double interval = 2;
  bool enabled = false, running = false;
  List<String> logs = [];
  Timer? timer;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    load();
    timer = Timer.periodic(const Duration(seconds: 1), (_) => poll());
    poll();
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    timer?.cancel();
    super.dispose();
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState s) {
    if (s == AppLifecycleState.resumed) poll();
  }

  Future<void> load() async {
    final sp = await SharedPreferences.getInstance();
    setState(() {
      provider = sp.getString('provider') ?? 'gemini';
      key.text = sp.getString('key') ?? '';
      final m = sp.getString('model') ?? '';
      model.text = (m.isEmpty || m == 'gemini-2.0-flash') ? defModel[provider]! : m;
      goal.text = sp.getString('goal') ?? '';
      interval = sp.getDouble('interval') ?? 2;
    });
  }

  Future<void> save() async {
    final sp = await SharedPreferences.getInstance();
    await sp.setString('provider', provider);
    await sp.setString('key', key.text.trim());
    await sp.setString('model', model.text.trim());
    await sp.setString('goal', goal.text.trim());
    await sp.setDouble('interval', interval);
  }

  Future<void> poll() async {
    try {
      final s = await ch.invokeMethod('status') as Map;
      final l = await ch.invokeMethod('logs') as List;
      if (!mounted) return;
      setState(() {
        enabled = s['enabled'] == true;
        running = s['running'] == true;
        logs = l.cast<String>().reversed.toList();
      });
    } catch (_) {}
  }

  void snack(String m) =>
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(m)));

  Future<void> start() async {
    if (!enabled) return snack('فعّل خدمة إمكانية الوصول أولاً');
    if (key.text.trim().isEmpty) return snack('أدخل مفتاح API');
    if (model.text.trim().isEmpty) return snack('أدخل اسم النموذج');
    if (goal.text.trim().isEmpty) return snack('اكتب ما تريده من اللعبة');
    await save();
    try {
      await ch.invokeMethod('start', {
        'provider': provider,
        'key': key.text.trim(),
        'model': model.text.trim(),
        'goal': goal.text.trim(),
        'interval': (interval * 1000).round(),
      });
    } on PlatformException {
      snack('الخدمة غير مفعّلة');
    }
  }

  Future<void> stop() async {
    await ch.invokeMethod('stop');
    poll();
  }

  @override
  Widget build(BuildContext context) {
    final lock = running;
    return Scaffold(
      appBar: AppBar(title: const Text('لاعبي الذكي 🎮')),
      body: ListView(padding: const EdgeInsets.all(16), children: [
        Card(
          child: Padding(
            padding: const EdgeInsets.all(14),
            child: Column(crossAxisAlignment: CrossAxisAlignment.start, children: [
              Row(children: [
                Icon(enabled ? Icons.check_circle : Icons.error,
                    color: enabled ? Colors.green : Colors.orange),
                const SizedBox(width: 8),
                Expanded(
                    child: Text(enabled
                        ? 'خدمة إمكانية الوصول مفعّلة'
                        : 'خدمة إمكانية الوصول غير مفعّلة')),
              ]),
              if (!enabled) ...[
                const SizedBox(height: 8),
                const Text(
                    'فعّل "Game AI" من إعدادات إمكانية الوصول. إن كان الخيار رمادياً: معلومات التطبيق ← ⋮ ← السماح بالإعدادات المقيّدة.',
                    style: TextStyle(fontSize: 12)),
                const SizedBox(height: 8),
                Wrap(spacing: 8, children: [
                  FilledButton(
                      onPressed: () => ch.invokeMethod('settings'),
                      child: const Text('إعدادات الوصول')),
                  OutlinedButton(
                      onPressed: () => ch.invokeMethod('appInfo'),
                      child: const Text('معلومات التطبيق')),
                ]),
              ],
            ]),
          ),
        ),
        const SizedBox(height: 12),
        DropdownButtonFormField<String>(
          value: provider,
          decoration: const InputDecoration(
              labelText: 'مزوّد الذكاء الاصطناعي', border: OutlineInputBorder()),
          items: const [
            DropdownMenuItem(value: 'gemini', child: Text('Google Gemini (يوجد حد مجاني)')),
            DropdownMenuItem(value: 'claude', child: Text('Claude')),
          ],
          onChanged: lock
              ? null
              : (v) => setState(() {
                    provider = v!;
                    model.text = defModel[v]!;
                  }),
        ),
        const SizedBox(height: 12),
        TextField(
          controller: key,
          enabled: !lock,
          obscureText: true,
          decoration: const InputDecoration(
              labelText: 'مفتاح API', border: OutlineInputBorder()),
        ),
        const SizedBox(height: 12),
        TextField(
          controller: model,
          enabled: !lock,
          textDirection: TextDirection.ltr,
          decoration: const InputDecoration(
              labelText: 'اسم النموذج', border: OutlineInputBorder()),
        ),
        const SizedBox(height: 12),
        TextField(
          controller: goal,
          enabled: !lock,
          minLines: 3,
          maxLines: 6,
          decoration: const InputDecoration(
              labelText: 'ماذا تريد من اللعبة؟',
              hintText: 'مثال: العب لعبة الزومبي، اجمع العملات وارفع المستوى وتجاهل الإعلانات',
              border: OutlineInputBorder()),
        ),
        const SizedBox(height: 8),
        Text('الفاصل بين كل خطوة: ${interval.round()} ثانية'),
        Slider(
          value: interval,
          min: 1,
          max: 5,
          divisions: 4,
          onChanged: lock ? null : (v) => setState(() => interval = v),
        ),
        const SizedBox(height: 4),
        running
            ? FilledButton.icon(
                style: FilledButton.styleFrom(backgroundColor: Colors.red.shade700),
                onPressed: stop,
                icon: const Icon(Icons.stop),
                label: const Text('إيقاف'))
            : FilledButton.icon(
                onPressed: start,
                icon: const Icon(Icons.play_arrow),
                label: const Text('ابدأ اللعب')),
        const SizedBox(height: 4),
        const Text('بعد الضغط يعود التطبيق للخلف ولديك 6 ثوانٍ لفتح اللعبة. زر "إيقاف" الأحمر يظهر فوق الشاشة.',
            style: TextStyle(fontSize: 12)),
        const SizedBox(height: 12),
        Container(
          height: 260,
          padding: const EdgeInsets.all(10),
          decoration: BoxDecoration(
              color: Colors.black26, borderRadius: BorderRadius.circular(12)),
          child: logs.isEmpty
              ? const Center(child: Text('السجل فارغ'))
              : ListView(children: [
                  for (final l in logs)
                    Padding(
                        padding: const EdgeInsets.only(bottom: 4),
                        child: Text(l, style: const TextStyle(fontSize: 12))),
                ]),
        ),
        const SizedBox(height: 12),
        const Text('تنبيه: الأتمتة قد تخالف شروط بعض الألعاب الأونلاين وقد تؤدي لحظر الحساب.',
            style: TextStyle(fontSize: 11, color: Colors.grey)),
      ]),
    );
  }
}
