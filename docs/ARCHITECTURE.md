# بنية المشروع وتدفق التنفيذ

## نظرة عامة

يتكون المشروع من مسارين منفصلين:

1. **محاكاة الحوسبة** في `simulation.compute`: Hosts وVMs وCloudlets، سياسات وضع VM، جدولة Cloudlet، نمذجة التكلفة، وتصدير نتائج Cloudlet.
2. **اختبارات الشبكة** في `simulation.network`: تعريف طوبولوجيا مستقلة، التحقق منها، وحساب مسارات مجسات الشبكة.

لا تُمرر أحجام الملفات أو نتائج مجسات الشبكة إلى نموذج تكلفة Cloudlet باعتبارها قياسات فعلية لنقل البيانات.

## محاكاة الحوسبة الأساسية

تسلسل `CompanyCloudSimulation`:

1. قراءة `SimulationConfig` والتحقق من القيم.
2. إنشاء Hosts وPEs، ثم تسجيل Datacenter وBroker.
3. إنشاء VMs وCloudlets وإعادة استخدام تعيينات VM المعتمدة.
4. إرسال القوائم وربط كل Cloudlet بـVM المحددة.
5. تشغيل CloudSim حتى اكتمال المحاكاة.
6. جمع Cloudlets المستلمة وخريطة VM–Host التي سجلها Broker.
7. حساب تكلفة VM من مدة الإنشاء إلى التدمير الفعلية، ثم تخصيص مكون CPU للـCloudlets.
8. إنشاء CSV والتحقق منه، ثم طباعة ملخص التصدير.

يُحفظ سجل دورة حياة VM في Datacenter مخصص؛ ذلك يسمح بحساب المدة من أحداث CloudSim بدل افتراض زمن ثابت.

## المقارنة الاقتصادية

يشغّل `EconomicComparisonRunner` ثلاثة ملفات VM مع نفس Hosts وعبء العمل:

- Economy: 1 vCPU، 2 GiB RAM، 50 GiB تخزين.
- Balanced: 2 vCPU، 4 GiB RAM، 100 GiB تخزين.
- Performance: 4 vCPU، 8 GiB RAM، 200 GiB تخزين.

تستخدم كل تجربة تهيئة CloudSim مستقلة. سياسة First Fit تفحص سعة PE المادية إضافةً إلى MIPS والذاكرة والتخزين وعرض النطاق. يسجل `VmCostCalculator` تكلفة VM، ثم يستخدم `CloudletCostAllocator` زمن CPU الفعلي لتوزيع تكلفة CPU على المهام دون مضاعفة RAM والتخزين.

التكلفة الكاملة تبقى غير متاحة ما دام نقل البيانات الفعلي غير مقاس. التقرير [`COST_ANALYSIS_RESULTS.txt`](../COST_ANALYSIS_RESULTS.txt) يسجل المجاميع الجزئية والافتراضات والقيود.

## مقارنة سياسات الجدولة

يجمع `SchedulingComparisonRunner` ستة سيناريوهات:

| وضع VM | جدولة Cloudlet |
|---|---|
| First Fit | TimeShared |
| First Fit | SpaceShared |
| Best Fit | TimeShared |
| Best Fit | SpaceShared |
| Worst Fit | TimeShared |
| Worst Fit | SpaceShared |

ويكرر E1 للتحقق من قابلية إعادة الإنتاج. عند استقبال جميع إقرارات إنشاء VM، يجب حفظ لقطة لقائمة VM وخريطة Host؛ CloudSim 3.0.3 يمسح قائمة VMs المنشأة عند تنظيف الـDatacenter. تم تعديل المشغّل لحفظ اللقطة قبل التنظيف. يبقى نجاح التجارب runtime بحاجة إلى تشغيل مؤكد.

## تصدير CSV

`CloudletCsvExporter` مسؤول عن:

- ربط النتائج بمعرف Cloudlet، وعدم اشتقاق VM أو Host من موضع القائمة.
- استخدام قيم CloudSim للتوقيتات والحالة.
- تنسيق UTF-8 وCSV مع escaping للفواصل والاقتباسات والأسطر الجديدة.
- إنشاء المجلد والكتابة إلى مسار المشروع النسبي.
- إعادة قراءة الملف بمحلل CSV والتحقق من العنوان وعدد الحقول والصفوف والقيم.

الأوقات أو التكلفة غير المتاحة تُكتب `N/A`. لا يعلن البرنامج نجاح التحقق إلا بعد إتمام التحقق من الملف المكتوب.

## نموذج الشبكة

`NetworkTopologyModel.approved()` يقدّم مخطط العقد والوصلات. يتحقق `NetworkValidator` من عدد العناصر والمعرفات والروابط وسلامة الاتصال. يضيف `NetworkTransferCalculator` زمن التسلسل إلى التأخير الانتشاري، ثم يقارن `AfaqWaeiNetworkSimulation` النتائج مع CloudSim `NetworkTopology`.

هذا نموذج مجسات منفردة، وليس محاكاة ازدحام أو شبكة مرتبطة بتدفق Cloudlet.
