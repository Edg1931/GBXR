Bot avatars (`<avatar>` from each profile in the repo-level `bots` folder).

`chief.glb` is Jack. The other crew models are not in the app yet. If a profile
names a `.glb` that is not in this folder, the stage loads `placeholder.glb`
and logs it. Replace a placeholder by adding a file of the same name. Keep these
animation names, which the app plays by state:
`idle`, `sleep`, `look_at_user`, `listen`, `think`, `talk`, `work`, plus the bot's
`signatureMoves`. A model without a matching animation falls back to `idle`.

Aura's see-through display only adds light. Dark coats, navy suits, and black
cloth look faint or vanish. Prefer light colors on the model.
