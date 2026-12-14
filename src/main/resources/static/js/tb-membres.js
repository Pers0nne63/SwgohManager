// Onglet Membres de la page Analyse BT
(function () {
    let membres = null;
    let requete = 0;
    let tri = { col: 2, sens: 1 };   // par défaut : vagues, les plus faibles en premier
    let initialise = false;

    const ratio = (a, b) => b > 0 ? a / b : null;
    const pct = r => r === null ? '-' : Math.round(100 * r) + ' %';
    const teinte = r => r === null ? 'text-slate-500'
        : r >= 0.85 ? 'text-emerald-400' : r >= 0.7 ? 'text-yellow-300' : 'text-red-500';
    const echapper = s => String(s).replace(/[&<>"]/g, c => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));
    const SELECT = 'bg-slate-900 border border-slate-700 rounded-xl px-3 py-2';
    const el = id => document.getElementById(id);
    const besoinsDe = m => {
        const part = ratio(m.tentes, m.dispo), eff = ratio(m.vagues, m.vaguesTentees);
        const zero = ratio(m.zeros, m.detTentes);
        const besoins = [];
        if (part !== null && part < 0.7) besoins.push('Relancer');
        if ((zero !== null && zero > 0.2) || (eff !== null && eff < 0.7)) besoins.push('Aider');
        return besoins;
    };

    // Évolution : écart entre la dernière et la première BT avec données
    const tendance = m => {
        const v = m.evolution.filter(x => x !== null);
        return v.length > 1 ? v[v.length - 1] - v[0] : null;
    };

    const detail = champ => m => m.detTentes ? m[champ] : null;

    const COLONNES = [
        ['Membre', m => m.nom],
        ['Combats tentés', m => ratio(m.tentes, m.dispo)],
        ['Vagues', m => ratio(m.vagues, m.vaguesMax)],
        ['Réussite des tentés', m => ratio(m.vagues, m.vaguesTentees)],
        ['Complets', detail('complets')],
        ['Incomplets', detail('incomplets')],
        ['0 vague', detail('zeros')],
        ['Évolution', tendance],
        ['Besoin', m => besoinsDe(m).length]
    ];

    const message = texte => el('membres-tbody').innerHTML =
        '<tr><td colspan="' + COLONNES.length + '" class="py-6">' + texte + '</td></tr>';

    function charger() {
        const numero = ++requete;
        membres = null;
        message('Chargement…');
        const params = new URLSearchParams({ nb: el('membres-nb').value });
        if (el('membres-round').value) params.set('round', el('membres-round').value);
        if (el('membres-planete').value) params.set('planete', el('membres-planete').value);
        fetch('/api/tb-membres?' + params)
            .then(r => { if (!r.ok) throw new Error(r.status); return r.json(); })
            .then(d => {
                if (numero !== requete) return;   // une demande plus récente est en cours
                membres = d.membres;
                remplirPlanetes(d.planetes);
                afficher();
            })
            .catch(() => { if (numero === requete) message('Impossible de charger les membres.'); });
    }

    function remplirPlanetes(planetes) {
        const select = el('membres-planete');
        const choix = select.value;
        select.innerHTML = '<option value="">Toutes les planètes</option>' + planetes.map(p =>
            '<option value="' + echapper(p.cle) + '">' + echapper(p.nom) + '</option>').join('');
        select.value = choix;
    }

    function ligne(m) {
        const part = ratio(m.tentes, m.dispo), eff = ratio(m.vagues, m.vaguesTentees);
        const global = ratio(m.vagues, m.vaguesMax);
        const besoins = besoinsDe(m);
        const barres = m.evolution.map(v => '<i class="inline-block w-2 bg-current '
            + teinte(v === null ? null : v / 100) + '" title="' + (v === null ? 'pas de donnée' : v + ' %')
            + '" style="height:' + (v === null ? 2 : Math.max(2, v / 4)) + 'px"></i>').join(' ');
        const compte = (n, couleur) => '<td class="px-3 ' + couleur + '" title="sur ' + m.detTentes
            + ' combats détaillés">' + (m.detTentes ? n : '-') + '</td>';
        return '<tr><td class="px-4 py-2 text-left font-bold">' + echapper(m.nom) + '</td>'
            + '<td class="px-3 ' + teinte(part) + '">' + m.tentes + ' / ' + m.dispo + ' (' + pct(part) + ')</td>'
            + '<td class="px-3 ' + teinte(global) + '">' + m.vagues + ' / ' + m.vaguesMax + ' (' + pct(global) + ')</td>'
            + '<td class="px-3 ' + teinte(eff) + '">' + pct(eff) + '</td>'
            + compte(m.complets, 'text-emerald-400') + compte(m.incomplets, 'text-amber-400')
            + compte(m.zeros, 'text-red-500')
            + '<td class="px-3">' + barres + '</td>'
            + '<td class="px-3">' + (besoins.join(' + ') || '-') + '</td></tr>';
    }

    // Les valeurs inconnues restent en bas, quel que soit le sens du tri
    function comparer(a, b) {
        const va = COLONNES[tri.col][1](a), vb = COLONNES[tri.col][1](b);
        if (va === null || vb === null) return (va === null) - (vb === null);
        const ecart = typeof va === 'string' ? va.localeCompare(vb, 'fr', { sensitivity: 'base' }) : va - vb;
        return tri.sens * ecart || a.nom.localeCompare(b.nom, 'fr');
    }

    function afficher() {
        COLONNES.forEach((c, i) => el('membres-th-' + i).textContent =
            c[0] + (i === tri.col ? (tri.sens === 1 ? ' ▲' : ' ▼') : ''));
        if (!membres) return;
        if (!membres.length) return message('Aucun résultat pour cette sélection.');
        el('membres-tbody').innerHTML = [...membres].sort(comparer).map(ligne).join('');
    }

    function options(liste) {
        return liste.map(o => '<option value="' + o[0] + '">' + o[1] + '</option>').join('');
    }

    window.initMembres = function () {
        if (initialise) return;
        initialise = true;
        el('tab-membres').innerHTML =
            '<div class="p-4 flex flex-wrap gap-3 text-sm">'
            + '<select id="membres-nb" class="' + SELECT + '">'
            + options([[5, '5 dernières BT'], [10, '10 dernières BT']]) + '</select>'
            + '<select id="membres-round" class="' + SELECT + '">'
            + options([['', 'Tous les rounds']].concat([1, 2, 3, 4, 5, 6].map(r => [r, 'Round ' + r]))) + '</select>'
            + '<select id="membres-planete" class="' + SELECT + '">'
            + options([['', 'Toutes les planètes']]) + '</select></div>'
            + '<div class="overflow-x-auto"><table class="w-full text-center text-xs whitespace-nowrap">'
            + '<thead class="bg-slate-850 text-slate-400"><tr>'
            + COLONNES.map((c, i) => '<th class="px-3 py-3' + (i === 0 ? ' text-left' : '') + '">'
                + '<button type="button" id="membres-th-' + i + '" class="font-semibold hover:text-amber-400"></button></th>').join('')
            + '</tr></thead><tbody id="membres-tbody" class="divide-y divide-slate-700/60"></tbody></table></div>';
        el('membres-nb').value = '10';
        el('membres-nb').addEventListener('change', charger);
        el('membres-planete').addEventListener('change', charger);
        el('membres-round').addEventListener('change', () => {
            el('membres-planete').value = '';   // la liste des planètes dépend du round
            charger();
        });
        COLONNES.forEach((c, i) => el('membres-th-' + i).addEventListener('click', () => {
            tri = { col: i, sens: tri.col === i ? -tri.sens : 1 };
            afficher();
        }));
        afficher();
        charger();
    };
})();