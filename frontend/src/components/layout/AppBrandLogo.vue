<template>
  <div class="app-brand-logo" :class="{ 'app-brand-logo--compact': compact }">
    <img :src="logoBrand" class="app-brand-logo__img" alt="DBMS" />
    <img :src="logoBrandDark" class="app-brand-logo__img app-brand-logo__img--dark" alt="DBMS" />
    <img :src="logoMark" class="app-brand-logo__mark" alt="DBMS" />
  </div>
</template>

<script>
import logoBrand from '@/assets/logo.svg';
import logoBrandDark from '@/assets/logo-dark.svg';
import logoMark from '@/assets/logo-mark.svg';

export default {
  name: 'AppBrandLogo',
  props: {
    compact: {
      type: Boolean,
      default: false
    }
  },
  data() {
    return {
      logoBrand,
      logoBrandDark,
      logoMark
    };
  }
};
</script>

<style lang="less" scoped>
.app-brand-logo {
  display: flex;
  align-items: center;
  min-width: 0;

  &__img {
    height: 24px;
    width: auto;
    max-width: 130px;
    display: block;
    object-fit: contain;
    object-position: left center;

    &--dark {
      display: none;
    }
  }

  &__mark {
    display: none;
    width: 32px;
    height: 32px;
  }

  &--compact {
    .app-brand-logo__img {
      height: 20px;
      max-width: 110px;
    }
  }
}

@media (max-width: 767px) {
  .app-brand-logo__img {
    display: none;

    &--dark {
      display: none;
    }
  }

  .app-brand-logo__mark {
    display: block;
  }
}

@media (min-width: 768px) {
  [data-theme='dark'] .app-brand-logo {
    .app-brand-logo__img {
      display: none;

      &--dark {
        display: block;
      }
    }
  }
}
</style>
