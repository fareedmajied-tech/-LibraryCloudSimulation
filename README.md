# محاكاة أفاق وعي للحوسبة السحابية

مشروع Java أكاديمي يستخدم **CloudSim 3.0.3** لمحاكاة موارد شركة أفاق وعي، ومقارنة سياسات وضع الآلات الافتراضية وجدولة المهام، وتقدير التكاليف التعليمية، وفحص طوبولوجيا شبكة منفصلة.

> **حالة التحقق الحالية:** تجميع ملفات Java الـ15 باستخدام JDK 21 وملفات JAR المحلية نجح سابقًا. محاولتا تشغيل المحاكاة لم تؤكدا بدء جلسة خلال 120 ثانية؛ لا توجد جلسة نشطة عند الفحص، وملف CSV غير موجود. النتائج الاقتصادية في [`COST_ANALYSIS_RESULTS.txt`](COST_ANALYSIS_RESULTS.txt) نتائج مسجلة سابقًا وليست إعادة تشغيل حديثة. التفاصيل في [`docs/VALIDATION.md`](docs/VALIDATION.md).

## المحتويات

- [المتطلبات](#المتطلبات)
- [بنية المشروع](#بنية-المشروع)
- [توثيق الكود وJavaDoc](#توثيق-الكود-وجافادوك)
- [الإعداد والتشغيل](#الإعداد-والتشغيل)
- [إعداد المحاكاة الأساسي](#إعداد-المحاكاة-الأساسي)
- [منهجية التكلفة](#منهجية-التكلفة)
- [تصدير نتائج Cloudlet](#تصدير-نتائج-cloudlet)
- [النموذج الشبكي وحدوده](#النموذج-الشبكي-وحدوده)
- [التقرير الأكاديمي](#التقرير-الأكاديمي)
- [التحقق والحالة الحالية](#التحقق-والحالة-الحالية)

## المتطلبات

- Java SE 21.
- CloudSim 3.0.3؛ لا يستهدف المشروع إصدارًا أحدث.
- Apache Commons Math 3.6.1.
- Eclipse IDE أو أدوات Java المكافئة.

توجد ملفات JAR المطلوبة محليًا داخل `lib/`، ويرتبط Eclipse بها بمسارات نسبية في `.classpath`؛ لذلك لا يعتمد إعداد Build Path على مجلد Downloads أو مسار جهاز بعينه. مصدر CloudSim مرفق لتصفح الأصناف داخل Eclipse. تراخيص CloudSim وCommons Math وإشعاراتهما محفوظة في `lib/licenses/`.

## بنية المشروع

```text
.classpath
lib/
├── cloudsim-3.0.3.jar
├── cloudsim-3.0.3-sources.jar
├── commons-math3-3.6.1.jar
└── licenses/
docs/
├── official/
│   ├── index.html
│   └── image/
│       ├── afaq-waei-compute-flow.svg
│       └── afaq-waei-network-topology.svg
└── ...
src/
└── simulation/
    ├── compute/
    │   ├── CompanyCloudSimulation.java
    │   ├── SchedulingComparisonRunner.java
    │   ├── FitVmAllocationPolicy.java
    │   ├── EconomicComparisonRunner.java
    │   ├── PricingConfiguration.java
    │   ├── VmCostCalculator.java
    │   ├── CloudletCostAllocator.java
    │   └── CloudletCsvExporter.java
    ├── network/
    │   ├── AfaqWaeiNetworkSimulation.java
    │   ├── NetworkTest01.java
    │   ├── model/
    │   │   ├── NetworkNode.java
    │   │   ├── NetworkLink.java
    │   │   ├── NetworkTopologyModel.java
    │   │   └── NetworkTransferCalculator.java
    │   └── validation/
    │       └── NetworkValidator.java
    └── io/
        └── CsvReportWriter.java
```

الملفات المصدرية مقسمة حسب المجال: `compute` لمحاكاة مركز البيانات والتكلفة والجدولة، و`network` لتعريف الشبكة وفحصها وتجارب الحزم. نتائج التكلفة المسجلة سابقًا محفوظة في جذر المشروع.

## توثيق الكود وJavaDoc

تبدأ ملفات Java الستة عشر بترويسة توضح الملف والحزمة والغرض والمسؤوليات والاعتماديات وموقع الصنف ضمن المعمارية. توثق JavaDoc الواجهات الأساسية والسجلات والمُنشئات وطرق التنفيذ المهمة، مع توضيح الوحدات والقيود والخوارزميات.

الفصل **Software Implementation & Code Documentation** في [`docs/official/index.html`](docs/official/index.html) يشرح أسماء الأصناف الفعلية وتوزيع الحزم وتدفق المحاكاة وإعدادات CloudSim ومعادلات الجدولة والتكلفة والشبكة، مع أمثلة تشغيل مطابقة للكود. الشروحات التفصيلية بالعربية، وأسماء الأنواع والمصطلحات البرمجية محفوظة كما في المصدر.

لتوليد JavaDoc والتحقق من الروابط والتوثيق باستخدام JDK 21، نفّذ من جذر المشروع:

```powershell
javadoc -Werror -Xdoclint:all -encoding UTF-8 `
    -classpath 'lib\cloudsim-3.0.3.jar;lib\commons-math3-3.6.1.jar' `
    -sourcepath 'src' `
    -d "$env:TEMP\LibraryCloudSimulation-javadoc" `
    -subpackages simulation
```

لا يُعد إنشاء JavaDoc أو نجاح التجميع دليلًا على تشغيل المحاكاة أو وجود CSV صالح؛ راجع [سجل التحقق](docs/VALIDATION.md) قبل اعتماد نتائج تشغيلية.

## الإعداد والتشغيل

### إعداد Eclipse

1. استورد مجلد المشروع الحالي كـ **Existing Projects into Workspace**.
2. استخدم JDK 21 للمشروع.
3. تأكد أن Eclipse حلّ مداخل JAR النسبية في `lib/` وأن **JRE System Library** مضبوط على JavaSE-21.
4. شغّل نقطة الدخول المناسبة باستخدام **Run As → Java Application**.

### نقاط الدخول

| نقطة الدخول | الغرض |
|---|---|
| `simulation.compute.CompanyCloudSimulation` | تشغيل المحاكاة الأساسية، جمع النتائج، ومحاولة تصدير CSV بعد اكتمالها |
| `simulation.compute.EconomicComparisonRunner` | مقارنة ملفات Economy وBalanced وPerformance وحساب التكلفة التعليمية |
| `simulation.compute.SchedulingComparisonRunner` | مقارنة First/Best/Worst Fit مع TimeShared وSpaceShared |
| `simulation.network.AfaqWaeiNetworkSimulation` | التحقق من الطوبولوجيا وتشغيل مجسات نقل منفصلة |
| `simulation.network.NetworkTest01` | اختبار تهيئة CloudSim 3.0.3 الأساسي |

ينشئ كل برنامج مستقل تقرير CSV خاصًا به في `results/csv/` بعد اكتماله. ملفات النتائج هي:

| البرنامج | ملف CSV |
|---|---|
| `CompanyCloudSimulation` | `afaq_waei_cloudlet_results.csv` — سجل لكل Cloudlet |
| `EconomicComparisonRunner` | `afaq_waei_economic_comparison.csv` — سجل لكل ملف VM اقتصادي |
| `SchedulingComparisonRunner` | `afaq_waei_scheduling_comparison.csv` — سجل لكل تجربة placement/scheduler من التجارب الست |
| `AfaqWaeiNetworkSimulation` | `afaq_waei_network_probes.csv` — سجل لكل مجس شبكة تم التحقق منه |
| `NetworkTest01` | `cloudsim_initialization_test.csv` — نتيجة اختبار التهيئة |

تُكتب الملفات بترميز UTF-8 وتُستبدل عند إعادة تشغيل البرنامج نفسه. ينشأ مجلد `results/csv` تلقائيًا. البرامج لا تعيد تشغيل CloudSim من أجل التصدير؛ كل CSV يُكتب بعد انتهاء تشغيل البرنامج وجمع نتائجه.

### التجميع والتشغيل من PowerShell

عيّن المتغيرين إلى مساري JAR المحليين، ثم نفّذ من جذر المشروع:

```powershell
$cloudsimJar = (Resolve-Path 'lib\cloudsim-3.0.3.jar').Path
$commonsMathJar = (Resolve-Path 'lib\commons-math3-3.6.1.jar').Path
$sources = Get-ChildItem -Path 'src' -Filter '*.java' -Recurse |
    ForEach-Object { $_.FullName }

New-Item -ItemType Directory -Force -Path 'bin' | Out-Null
javac -encoding UTF-8 -source 21 -target 21 `
    -cp "$cloudsimJar;$commonsMathJar" -d 'bin' $sources
```

بعد نجاح التجميع، شغّل نقطة دخول واحدة في كل مرة:

```powershell
java -cp "bin;$cloudsimJar;$commonsMathJar" simulation.compute.CompanyCloudSimulation
```

شغّل الأوامر من جذر المشروع؛ تُكتب النتائج في `results/csv/` نسبةً إلى مجلد العمل الحالي. استبدل اسم الفئة لتشغيل تجربة أخرى. يُعاد تهيئة CloudSim لكل تجربة داخل مشغّلي المقارنة؛ لا تدمج نتائج تشغيلين مختلفين على أنها تجربة واحدة.

## إعداد المحاكاة الأساسي

القيم الافتراضية في `CompanyCloudSimulation.SimulationConfig.defaults()`:

- 6 Hosts، لكل منها 8 PEs و20,000 MIPS.
- 32,768 MiB RAM و1,000,000 MiB تخزين و10,000 Mbps لكل Host.
- 12 VM و18 Cloudlet.
- جدولة VM على Host باستخدام `VmSchedulerTimeShared`.

تُنشأ علاقات Cloudlet–VM من تعيينات Requirement 3، وتُجمع نتائج التنفيذ بعد انتهاء CloudSim. لا تُستنتج أرقام Host من أرقام VM؛ تُستخدم خريطة التخصيص الفعلية.

## منهجية التكلفة

أسعار `PricingConfiguration` افتراضات تعليمية وليست أسعار مزوّد سحابي. يستخدم `CompanyCloudSimulation` نموذج نقل البيانات الفعلي، ولذلك تبقى تكلفة bandwidth غير متاحة عند غياب قياس GB فعلي. أما `EconomicComparisonRunner` فيستخدم نموذجًا تعليميًا بديلًا للسعة المحجوزة: `0.01 USD/GB × 450 GB لكل Gbps-hour = 4.50 USD/Gbps-hour`، ويفوتر عرض النطاق المحجوز طوال عمر VM. هذا تقدير افتراضي لا يقيس حركة المرور ولا يمثل سعر مزوّد؛ يجب عدم خلطه مع النتائج التاريخية الجزئية أدناه.

تُحسب التكلفة المحجوزة هكذا: `(VM bandwidth Mbps / 1000) × (عمر VM بالثواني / 3600) × سعر Gbps-hour`. لا تُكرر رسوم RAM أو التخزين أو bandwidth كاملة على كل Cloudlet.

في تصدير Cloudlet، تُوزع **تكلفة CPU المحجوزة للـVM فقط** على Cloudlets التابعة لها بنسبة `Cloudlet.getActualCPUTime()`. لا تُستخدم أحجام ملفات Cloudlet كبديل عن قياس نقل الشبكة. التفاصيل الرقمية المسجلة موجودة في [`COST_ANALYSIS_RESULTS.txt`](COST_ANALYSIS_RESULTS.txt)، وهي نتائج تاريخية لا تتضمن نموذج السعة المحجوزة الجديد ولم تُعَد تجربتها بعد.

## تصدير نتائج Cloudlet

المسار النسبي المستهدف:

```text
results/csv/afaq_waei_cloudlet_results.csv
```

يحافظ الملف على الأعمدة والترتيب التاليين:

```text
CloudletId,VMId,HostId,StartTime,FinishTime,ExecutionTime,Cost,Status
```

`ExecutionTime` هو زمن CPU الفعلي الذي يعيده CloudSim، وليس بالضرورة `FinishTime - StartTime`. تمثيل القيمة غير المتاحة هو `N/A`. ينشأ الملف بعد جمع نتائج المحاكاة، ثم يتحقق المصدّر من العنوان وعدد الأعمدة والصفوف ومطابقة القيم للسجلات. **لا تعتبر التصدير ناجحًا قبل وجود الملف والتحقق منه فعليًا.**

## النموذج الشبكي وحدوده

يعرّف `NetworkTopologyModel` طوبولوجيا من 16 عقدة و15 وصلة، ويتحقق `NetworkValidator` من هوية العقد والوصلات واتصال الرسم البياني. يستخدم `AfaqWaeiNetworkSimulation` مجسات CloudSim بحجم 1 Mbit للتحقق من التأخير الانتشاري وزمن التسلسل.

المجسات اختبارات منفصلة؛ لا تحاكي ازدحام الوصلات أو الطوابير أو تنافس تدفقات متعددة. كما أنها غير مرتبطة بأحمال Cloudlet في تجارب التكلفة. لذلك لا تمثل نتائجها قياسًا لنقل بيانات Cloudlet.

## التقرير الأكاديمي

النسخة المعتمدة للعمل والتحديث هي [`docs/official/index.html`](docs/official/index.html)، وأصولها المحلية في `docs/official/image/`. تتضمن رسومات SVG لطوبولوجيا الشبكة وتدفق محاكاة الحوسبة ورسوم مقارنة تاريخية للتكلفة والأداء، إضافة إلى مصدر Mermaid لمخطط الفرق. قيم الرسوم مقارنة تاريخية وليست تشغيلًا جديدًا. ملف PDF الرسمي لم يُنشأ بعد.

راجع [`docs/REQUIREMENTS_AUDIT.md`](docs/REQUIREMENTS_AUDIT.md) لمطابقة بنود المقرر وحالة كل بند، و[`docs/VALIDATION.md`](docs/VALIDATION.md) لأدلة التحقق والقيود.

## التحقق والحالة الحالية

راجع [`docs/VALIDATION.md`](docs/VALIDATION.md) لسجل التحقق والقيود المعروفة. عند ظهور مخرجات قديمة، نفّذ تنظيفًا وإعادة بناء للمشروع في Eclipse قبل اعتماد النتائج؛ يجب أن يحترم توزيع Economy حد 8 PEs لكل Host، لا حد MIPS وحده.
